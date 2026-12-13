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

    @Test
    fun brokerRedeliveryDoesNotTakeAScheduledRetryClaim() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T15:00:00Z"))
            val row = (claimed as DeliveryClaim.Ready).entry
            repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:00:00Z"), Duration.ofHours(24)) {
                ClaimOutcome(
                    status = DeliveryStatus.DEFERRED,
                    providerMessageId = null,
                    errorMessage = "provider down",
                    nextAttemptAt = Instant.parse("2026-06-02T15:01:00Z"),
                    attemptCount = 1,
                    firstAttemptAt = Instant.parse("2026-06-02T15:00:00Z"),
                )
            }
            val owned =
                repository.claimDeferred(
                    row.id,
                    Instant.parse("2026-06-02T15:01:00Z"),
                    Instant.parse("2026-06-02T14:00:00Z"),
                )
            assertEquals(DeliveryStatus.CLAIMED, owned?.status)
            assertEquals(Instant.parse("2026-06-02T15:01:00Z"), owned?.nextAttemptAt)

            val redelivery =
                repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T14:00:00Z"))
            assertEquals(DeliveryClaim.Skip, redelivery)

            val stored =
                QuarkusTransaction.requiringNew().call {
                    repository.history(userId, NotificationEventType.TEST_SCHEDULED, null, null).single()
                }
            assertEquals(DeliveryStatus.CLAIMED, stored.status)
            assertEquals(Instant.parse("2026-06-02T15:01:00Z"), stored.nextAttemptAt)
            assertEquals(row.providerKey, stored.providerKey)
        } finally {
            delete(sourceEventId)
        }
    }

    @Test
    fun aScheduledRetrySurvivesANewTransactionAndIsNotClaimedEarly() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T15:00:00Z"))
            val row = (claimed as DeliveryClaim.Ready).entry
            val outcome =
                repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:00:00Z"), Duration.ofHours(24)) {
                    ClaimOutcome(
                        status = DeliveryStatus.DEFERRED,
                        providerMessageId = null,
                        errorMessage = "provider down",
                        nextAttemptAt = Instant.parse("2026-06-02T15:02:00Z"),
                        attemptCount = 2,
                        firstAttemptAt = Instant.parse("2026-06-02T15:00:00Z"),
                    )
                }
            assertEquals(DeliveryStatus.DEFERRED, outcome?.status)
            val stored =
                QuarkusTransaction.requiringNew().call {
                    repository.history(userId, NotificationEventType.TEST_SCHEDULED, null, null).single()
                }
            assertEquals(2, stored.attemptCount)
            assertEquals(Instant.parse("2026-06-02T15:02:00Z"), stored.nextAttemptAt)
            assertEquals(Instant.parse("2026-06-02T15:00:00Z"), stored.firstAttemptAt)
            assertEquals(
                null,
                repository.claimDeferred(row.id, Instant.parse("2026-06-02T15:01:00Z"), Instant.parse("2026-06-02T14:00:00Z")),
            )
        } finally {
            delete(sourceEventId)
        }
    }

    @Test
    fun retryBudgetSurvivesAndCanBeClearedWithoutMovingTheDedupClock() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T15:00:00Z"))
            val row = (claimed as DeliveryClaim.Ready).entry
            repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:00:00Z"), Duration.ofHours(24)) {
                ClaimOutcome(
                    status = DeliveryStatus.DEFERRED,
                    providerMessageId = null,
                    errorMessage = "provider down",
                    nextAttemptAt = Instant.parse("2026-06-02T15:01:00Z"),
                    attemptCount = 1,
                    firstAttemptAt = Instant.parse("2026-06-02T15:00:00Z"),
                    retryBudgetStartedAt = Instant.parse("2026-06-02T15:00:00Z"),
                    updateRetryBudget = true,
                )
            }
            val scheduled =
                QuarkusTransaction.requiringNew().call {
                    repository.history(userId, NotificationEventType.TEST_SCHEDULED, null, null).single()
                }
            assertEquals(Instant.parse("2026-06-02T15:00:00Z"), scheduled.retryBudgetStartedAt)

            val owned =
                repository.claimDeferred(
                    row.id,
                    Instant.parse("2026-06-02T15:01:00Z"),
                    Instant.parse("2026-06-02T14:00:00Z"),
                )
            assertEquals(DeliveryStatus.CLAIMED, owned?.status)
            repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:01:00Z"), Duration.ofHours(24)) {
                ClaimOutcome(
                    status = DeliveryStatus.DEFERRED,
                    providerMessageId = null,
                    errorMessage = null,
                    nextAttemptAt = Instant.parse("2026-06-02T19:00:00Z"),
                    updateRetryBudget = true,
                )
            }
            val cleared =
                QuarkusTransaction.requiringNew().call {
                    repository.history(userId, NotificationEventType.TEST_SCHEDULED, null, null).single()
                }
            assertEquals(null, cleared.retryBudgetStartedAt)
            assertEquals(Instant.parse("2026-06-02T15:00:00Z"), cleared.firstAttemptAt)
        } finally {
            delete(sourceEventId)
        }
    }

    @Test
    fun aFinalFailureIsNotRetried() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T15:00:00Z"))
            val row = (claimed as DeliveryClaim.Ready).entry
            repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:00:00Z"), Duration.ofHours(24)) {
                ClaimOutcome(
                    status = DeliveryStatus.FAILED,
                    providerMessageId = null,
                    errorMessage = "provider down",
                    attemptCount = 5,
                    firstAttemptAt = Instant.parse("2026-06-02T14:00:00Z"),
                )
            }
            val due =
                repository.dueDeferred(
                    Instant.parse("2026-06-02T18:00:00Z"),
                    50,
                    Instant.parse("2026-06-02T17:00:00Z"),
                )
            assertTrue(due.none { it.id == row.id })
            assertEquals(
                null,
                repository.claimDeferred(row.id, Instant.parse("2026-06-02T18:00:00Z"), Instant.parse("2026-06-02T17:00:00Z")),
            )
        } finally {
            delete(sourceEventId)
        }
    }

    @Test
    fun twoWorkersCannotBothClaimOneDueRetry() {
        val sourceEventId = UUID.randomUUID()
        val userId = UUID.randomUUID()
        try {
            val claimed = repository.beginClaim(draft(sourceEventId, userId), Instant.parse("2026-06-02T15:00:00Z"))
            val row = (claimed as DeliveryClaim.Ready).entry
            repository.withOwnedClaim(row.id, Instant.parse("2026-06-02T15:00:00Z"), Duration.ofHours(24)) {
                ClaimOutcome(
                    status = DeliveryStatus.DEFERRED,
                    providerMessageId = null,
                    errorMessage = "provider down",
                    nextAttemptAt = Instant.parse("2026-06-02T15:01:00Z"),
                    attemptCount = 1,
                    firstAttemptAt = Instant.parse("2026-06-02T15:00:00Z"),
                )
            }
            val wins = AtomicInteger()
            val pool = Executors.newFixedThreadPool(2)
            try {
                listOf(1, 2)
                    .map {
                        pool.submit {
                            val owned =
                                repository.claimDeferred(
                                    row.id,
                                    Instant.parse("2026-06-02T15:01:00Z"),
                                    Instant.parse("2026-06-02T14:00:00Z"),
                                )
                            if (owned != null) wins.incrementAndGet()
                        }
                    }.forEach { it.get(10, TimeUnit.SECONDS) }
                assertEquals(1, wins.get())
            } finally {
                pool.shutdownNow()
            }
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
