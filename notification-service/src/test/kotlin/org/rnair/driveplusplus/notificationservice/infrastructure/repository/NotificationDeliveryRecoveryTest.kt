package org.rnair.driveplusplus.notificationservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.repository.ClaimOutcome
import org.rnair.driveplusplus.notificationservice.core.repository.DeliveryClaim
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@QuarkusTest
class NotificationDeliveryRecoveryTest {
    @Inject
    lateinit var repository: NotificationLogRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun concurrentClaimsCreateOneRowAndOneSendPermit() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.now())
        val id = (claimed as DeliveryClaim.Ready).entry.id
        val sends = AtomicInteger()
        val pool = Executors.newFixedThreadPool(2)
        try {
            listOf(1, 2)
                .map {
                    pool.submit {
                        repository.withOwnedClaim(id, Instant.now(), Duration.ofHours(24)) {
                            sends.incrementAndGet()
                            Thread.sleep(300)
                            ClaimOutcome(DeliveryStatus.SENT, "provider-1", null)
                        }
                    }
                }.forEach { it.get(10, TimeUnit.SECONDS) }
            assertEquals(1, sends.get())
            assertEquals(1L, count(sourceEventId))
            assertEquals(DeliveryStatus.SENT.name, status(sourceEventId))
        } finally {
            pool.shutdownNow()
            delete(sourceEventId)
        }
    }

    @Test
    fun anAbandonedClaimOutsideTheWindowIsUncertainAndIsNotSendable() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.now())
            assertTrue(claimed is DeliveryClaim.Ready)
            val row = (claimed as DeliveryClaim.Ready).entry
            val outcome =
                repository.withOwnedClaim(row.id, row.claimedAt.plus(Duration.ofHours(25)), Duration.ofHours(24)) {
                    error("expired claim must not send")
                }
            assertEquals(null, outcome)
            val again =
                repository.withOwnedClaim(row.id, row.claimedAt.plus(Duration.ofHours(26)), Duration.ofHours(24)) {
                    error("uncertain claim must not send")
                }
            assertEquals(null, again)
            assertEquals(DeliveryStatus.UNCERTAIN.name, status(sourceEventId))
        } finally {
            delete(sourceEventId)
        }
    }

    private fun draft(
        sourceEventId: UUID,
        userId: UUID,
    ) = NotificationLogEntry(
        id = UUID.randomUUID(),
        userId = userId,
        sourceEventId = sourceEventId,
        eventType = NotificationEventType.TEST_SCHEDULED,
        channel = NotificationChannel.EMAIL,
        status = DeliveryStatus.CLAIMED,
        providerMessageId = null,
        sentAt = Instant.now(),
        errorMessage = null,
        providerKey = UUID.randomUUID(),
        claimedAt = Instant.now(),
    )

    private fun count(sourceEventId: UUID): Long =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT count(*) FROM notification_log WHERE source_event_id = ?1")
                .setParameter(1, sourceEventId)
                .singleResult
                .toString()
                .toLong()
        }

    private fun status(sourceEventId: UUID): String =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT status FROM notification_log WHERE source_event_id = ?1")
                .setParameter(1, sourceEventId)
                .singleResult
                .toString()
        }

    private fun delete(sourceEventId: UUID) {
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery("DELETE FROM notification_log WHERE source_event_id = ?1")
                .setParameter(1, sourceEventId)
                .executeUpdate()
        }
    }
}
