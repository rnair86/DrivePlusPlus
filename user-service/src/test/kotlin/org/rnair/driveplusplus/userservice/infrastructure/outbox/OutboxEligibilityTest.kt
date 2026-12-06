package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.Eligibility
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxRow
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Alternative
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.transaction.Status
import jakarta.transaction.TransactionSynchronizationRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID

/** Stands in for a service's own check. Only active in profiles that enable it. */
@Alternative
@ApplicationScoped
class ServiceEligibility : OutboxEligibility {
    @Volatile var rule: (OutboxRow) -> Eligibility = { Eligibility.SEND }

    override fun evaluate(row: OutboxRow) = rule(row)
}

@QuarkusTest
@TestProfile(OutboxEligibilityTestProfile::class)
class OutboxEligibilityTest {
    @Inject lateinit var eligibility: OutboxEligibility

    @Inject lateinit var service: ServiceEligibility

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var publisher: DomainEventPublisher

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var support: OutboxTestSupport

    @Inject lateinit var transactions: TransactionSynchronizationRegistry

    @Inject lateinit var em: EntityManager

    private val eventIds = mutableListOf<UUID>()

    @BeforeEach
    fun reset() {
        service.rule = { Eligibility.SEND }
    }

    @AfterEach
    fun cleanUp() = support.deleteOutbox(eventIds)

    private fun relay(sender: OutboxSenderSpy) =
        OutboxRelay(repository, sender, eligibility, mapper, Duration.ofSeconds(5), 50, Duration.ofSeconds(30), Duration.ofMinutes(1))

    private fun record(vararg marks: String): List<UUID> {
        val envelopes =
            marks.map {
                EventEnvelope(
                    eventType = "user.status.changed",
                    source = "identity-service",
                    payload =
                        mapOf("mark" to it),
                )
            }
        QuarkusTransaction.requiringNew().run { envelopes.forEach(publisher::publish) }
        eventIds += envelopes.map { it.eventId }
        return envelopes.map { it.eventId }
    }

    private fun suppressed(id: UUID) =
        support.single("select suppressed_at is not null from outbox_events where event_id = ?1", id)[0] as Boolean

    @Test
    fun serviceBeanReplacesTheDefaultCheck() {
        assertTrue(eligibility is ServiceEligibility, "the injected check is the service's, not the send-everything default")
    }

    @Test
    fun suppressedEventIsNeverSentOrMarkedPublishedAndIsNotClaimedAgain() {
        val (stale, current) = record("stale", "current")
        service.rule = { if (it.payloadJson.contains("stale")) Eligibility.SUPPRESS else Eligibility.SEND }
        val sender = OutboxSenderSpy()

        assertEquals(1, relay(sender).drain(), "suppression does not stop the drain and is not counted as published")

        assertEquals(listOf(current), sender.sent.map { it.eventId })
        val row = support.row(stale)
        assertEquals(false, row[0], "not recorded as broker-published")
        assertEquals(0, (row[1] as Number).toInt(), "no send attempt was made")
        assertNull(row[2])
        assertTrue(suppressed(stale), "terminal suppressed outcome is recorded")

        assertEquals(0, relay(sender).drain())
        assertEquals(1, sender.sent.size, "a suppressed row is not claimed again")
    }

    @Test
    fun checkRunsInsideTheClaimTransactionSoTheServiceCanLockItsOwnState() {
        record("any")
        var status: Int? = null
        var lockedWhileChecking: Long? = null
        service.rule = {
            status = transactions.transactionStatus
            // A second transaction must not be able to claim the row this check is looking at
            lockedWhileChecking =
                QuarkusTransaction.requiringNew().call {
                    support.count("select count(*) from (select id from outbox_events where id = ?1 for update skip locked) s", it.id)
                }
            Eligibility.SEND
        }

        relay(OutboxSenderSpy()).drain()

        assertEquals(Status.STATUS_ACTIVE, status)
        assertEquals(0L, lockedWhileChecking, "the claimed row is locked while the check runs")
    }

    private fun nextAttemptIsInTheFuture(id: UUID) =
        support.single(
            "select next_attempt_at > clock_timestamp() + interval '20 seconds' from outbox_events where event_id = ?1",
            id,
        )[0] as Boolean

    private fun correlationId(id: UUID) = support.single("select correlation_id from outbox_events where event_id = ?1", id)[0]

    private fun assertDurableClassNameOnlyFailure(
        id: UUID,
        expectedError: String? = null,
    ) {
        val row = support.row(id)
        assertEquals(false, row[0])
        assertEquals(1, (row[1] as Number).toInt(), "the failed attempt is counted despite the rollback")
        val error = row[2] as String
        if (expectedError !=
            null
        ) {
            assertEquals(expectedError, error)
        } else {
            assertTrue(Regex("[A-Za-z]+").matches(error), "class name only: $error")
        }
        assertTrue(!error.contains("zero") && !error.contains("division"), "no database message text: $error")
        assertTrue(nextAttemptIsInTheFuture(id), "backoff was persisted")
    }

    @Test
    fun postgresErrorInTheCheckIsRolledBackAndRecordedDurablyWithoutBlockingNewerRows() {
        val (poison, healthy) = record("poison", "healthy")
        service.rule = {
            if (it.payloadJson.contains("poison")) em.createNativeQuery("select 1/0").singleResult
            Eligibility.SEND
        }
        val sender = OutboxSenderSpy()
        val relay = relay(sender)

        assertEquals(0, relay.drain(), "the failing check stops this tick")
        assertTrue(sender.sent.isEmpty())
        assertDurableClassNameOnlyFailure(poison)

        assertEquals(1, relay.drain(), "the backed-off row no longer blocks the oldest-first claim")
        assertEquals(listOf(healthy), sender.sent.map { it.eventId })
    }

    @Test
    fun databaseErrorSwallowedByTheCheckLeavesTheTransactionUnusableAndIsRecordedAsAFailure() {
        val id = record("any").single()
        service.rule = {
            runCatching { em.createNativeQuery("select 1/0").singleResult }
            Eligibility.SEND
        }
        val sender = OutboxSenderSpy()
        val relay = relay(sender)

        assertEquals(0, relay.drain())

        assertTrue(sender.sent.isEmpty(), "nothing is sent on an unusable transaction")
        assertDurableClassNameOnlyFailure(id, expectedError = "RollbackOnly")
        assertEquals(0, relay.drain(), "backed off")
    }

    @Test
    fun partialWritesMadeByAFailingCheckAreRolledBack() {
        val id = record("any").single()
        service.rule = {
            em.createNativeQuery("update outbox_events set correlation_id = 'partial' where id = ?1").setParameter(1, it.id).executeUpdate()
            error("secret state")
        }

        assertEquals(0, relay(OutboxSenderSpy()).drain())

        assertNull(correlationId(id), "the check's own write did not commit")
        assertDurableClassNameOnlyFailure(id, expectedError = "IllegalStateException")
    }

    @Test
    fun failureRecordedAfterTheClaimLockIsReleasedNeverOverwritesPublishedOrSuppressedRows() {
        val (published, suppressed, pending) = record("a", "b", "c")
        val ids =
            listOf(published, suppressed, pending).map {
                (support.single("select id from outbox_events where event_id = ?1", it)[0] as Number).toLong()
            }
        support.execute("update outbox_events set published_at = now(), attempts = 1 where event_id = ?1", published)
        support.execute("update outbox_events set suppressed_at = now() where event_id = ?1", suppressed)

        val updated =
            ids.map { id ->
                QuarkusTransaction.requiringNew().call {
                    repository.markFailed(
                        id,
                        "LateFailure",
                        Duration.ofSeconds(30),
                        Duration.ofMinutes(1),
                    )
                }
            }

        assertEquals(listOf(0, 0, 1), updated, "only the still-pending row is touched")
        assertNull(support.row(published)[2])
        assertEquals(1, (support.row(published)[1] as Number).toInt())
        assertEquals(true, support.row(published)[0])
        assertNull(support.row(suppressed)[2])
        assertEquals(0, (support.row(suppressed)[1] as Number).toInt())
        assertTrue(suppressed(suppressed))
        assertEquals("LateFailure", support.row(pending)[2])
    }

    @Test
    fun failingCheckIsAFailedAttemptWithBackoffAndNothingIsSent() {
        val id = record("any").single()
        service.rule = { error("secret state ${it.payloadJson}") }
        val sender = OutboxSenderSpy()
        val relay = relay(sender)

        assertEquals(0, relay.drain())

        assertTrue(sender.sent.isEmpty())
        val row = support.row(id)
        assertEquals(false, row[0])
        assertEquals(1, (row[1] as Number).toInt())
        assertEquals("IllegalStateException", row[2], "class name only, never the message")
        assertNotNull(support.single("select next_attempt_at from outbox_events where event_id = ?1", id)[0])
        assertEquals(0, relay.drain(), "backed off")
        assertTrue(!suppressed(id))
    }
}
