package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.OutboxCleanup
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRelayScheduler
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/** Failing sender that can burn time first, as a real broker send that stalls before it fails does. */
private class FailingSender(
    private val failFor: Set<UUID>,
    private val delayMs: Long = 0,
) : OutboxSender {
    val attempted = CopyOnWriteArrayList<UUID>()

    override fun send(envelope: EventEnvelope<*>): CompletableFuture<Void> {
        attempted += envelope.eventId
        if (delayMs > 0) Thread.sleep(delayMs)
        return if (envelope.eventId in failFor) {
            CompletableFuture.failedFuture(IllegalStateException("broker said no"))
        } else {
            CompletableFuture.completedFuture(null)
        }
    }
}

/** Backoff, head-of-line isolation and retention cleanup, in a separate application and schema. */
@QuarkusTest
@TestProfile(OutboxRelayTestProfile::class)
class OutboxHardeningTest {
    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var publisher: DomainEventPublisher

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var support: OutboxTestSupport

    private val eventIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanUp() = support.deleteOutbox(eventIds)

    private fun relay(
        sender: OutboxSender,
        base: Duration,
        max: Duration = Duration.ofMinutes(1),
    ) = OutboxRelay(repository, sender, SendEveryEvent(), mapper, Duration.ofSeconds(10), 50, base, max)

    private fun record(count: Int): List<UUID> {
        val envelopes =
            (1..count).map {
                EventEnvelope(eventType = "user.status.changed", source = "identity-service", payload = mapOf("n" to it))
            }
        QuarkusTransaction.requiringNew().run { envelopes.forEach(publisher::publish) }
        eventIds += envelopes.map { it.eventId }
        return envelopes.map { it.eventId }
    }

    private fun present(ids: List<UUID>) = ids.sumOf { support.count("select count(*) from outbox_events where event_id = ?1", it) }

    private fun seconds(
        eventId: UUID,
        sql: String,
    ) = (support.single(sql, eventId)[0] as Number).toDouble()

    @Test
    fun backoffStartsWhenTheSlowFailureIsRecordedNotWhenTheTransactionBegan() {
        val id = record(1).single()
        // The send takes longer than the base delay. Measured from transaction start the row would already be due.
        val sender = FailingSender(setOf(id), delayMs = 1_500)
        val relay = relay(sender, base = Duration.ofSeconds(1))

        assertEquals(0, relay.drain())
        assertEquals(1, sender.attempted.size)

        val wait = seconds(id, "select extract(epoch from next_attempt_at - last_attempt_at) from outbox_events where event_id = ?1")
        assertTrue(wait in 1.0..1.5, "waits the full base delay after the failure, was $wait")
        val untilDue = seconds(id, "select extract(epoch from next_attempt_at - clock_timestamp()) from outbox_events where event_id = ?1")
        assertTrue(untilDue > 0.3, "still backed off right after the failed attempt, was $untilDue")

        assertEquals(0, relay.drain())
        assertEquals(1, sender.attempted.size, "backed-off row is not sent again")
    }

    @Test
    fun backoffDoublesIsCappedAndStaysBoundedForHugeAttemptCounts() {
        val id = record(1).single()
        val expected = mapOf(0 to 1.0, 1 to 2.0, 2 to 4.0, 3 to 5.0, 25 to 5.0, 1_000_000 to 5.0)

        expected.forEach { (attempts, seconds) ->
            support.execute("update outbox_events set attempts = ?2 where event_id = ?1", id, attempts)
            val rowId = (support.single("select id from outbox_events where event_id = ?1", id)[0] as Number).toLong()
            QuarkusTransaction.requiringNew().run { repository.markFailed(rowId, "X", Duration.ofSeconds(1), Duration.ofSeconds(5)) }
            val wait = seconds(id, "select extract(epoch from next_attempt_at - last_attempt_at) from outbox_events where event_id = ?1")
            assertTrue(wait in seconds..seconds + 0.2, "attempts=$attempts waits $seconds s, was $wait")
        }
    }

    @Test
    fun laterTickProgressesPastAPoisonRowWhileItIsBackedOff() {
        val (poison, healthy) = record(2)
        val sender = FailingSender(setOf(poison))
        val relay = relay(sender, base = Duration.ofSeconds(30))

        assertEquals(0, relay.drain(), "first tick stops at the failing oldest row")
        assertEquals(listOf(poison), sender.attempted.toList())
        assertEquals(false, support.row(healthy)[0])

        assertEquals(1, relay.drain(), "next tick skips the backed-off row and delivers the newer one")
        assertEquals(listOf(poison, healthy), sender.attempted.toList())
        assertEquals(true, support.row(healthy)[0])
        assertEquals(false, support.row(poison)[0], "poison row stays pending")
        assertEquals(1, (support.row(poison)[1] as Number).toInt())
        assertEquals("IllegalStateException", support.row(poison)[2])
    }

    @Test
    fun backedOffRowIsClaimedAgainOnceDue() {
        val id = record(1).single()
        val sender = FailingSender(setOf(id))
        val relay = relay(sender, base = Duration.ofMillis(300))

        assertEquals(0, relay.drain())
        assertEquals(0, relay.drain())
        assertEquals(1, sender.attempted.size, "not due yet")
        Thread.sleep(400)

        assertEquals(0, relay.drain())
        assertEquals(2, sender.attempted.size, "retried after the delay")
        assertEquals(2, (support.row(id)[1] as Number).toInt())
    }

    @Test
    fun cleanupRemovesOnlyFinishedRowsPastRetentionInBoundedBatches() {
        val ids = record(9)
        val (oldPublished, oldSuppressed, recentPublished, pending) =
            listOf(
                ids.subList(0, 5),
                ids.subList(5, 6),
                ids.subList(6, 7),
                ids.subList(7, 9),
            )
        oldPublished.forEach {
            support.execute(
                "update outbox_events set published_at = now() - interval '8 days' where event_id = ?1",
                it,
            )
        }
        oldSuppressed.forEach {
            support.execute(
                "update outbox_events set suppressed_at = now() - interval '8 days' where event_id = ?1",
                it,
            )
        }
        recentPublished.forEach {
            support.execute(
                "update outbox_events set published_at = now() - interval '1 day' where event_id = ?1",
                it,
            )
        }

        val cutoff = Instant.now().minus(Duration.ofDays(7))
        val firstBatch = QuarkusTransaction.requiringNew().call { repository.deleteFinishedBefore(cutoff, 2) }
        assertEquals(2, firstBatch, "a batch never exceeds its limit")

        val cleanup = OutboxCleanup(repository, Duration.ofDays(7), 2)
        assertEquals(4, cleanup.purge(), "the remaining old rows go in further batches")

        assertEquals(3L, present(recentPublished + pending), "recent and pending rows are kept")
        assertEquals(0L, present(oldPublished + oldSuppressed))
    }

    @Test
    fun schedulerRunsCleanupOnItsOwnThread() {
        val old = record(2)
        old.forEach { support.execute("update outbox_events set published_at = now() - interval '9 days' where event_id = ?1", it) }
        val relay = relay(FailingSender(emptySet()), Duration.ZERO)
        val scheduler =
            OutboxRelayScheduler(
                relay,
                OutboxCleanup(repository, Duration.ofDays(7), 500),
                false,
                Duration.ofSeconds(1),
                true,
                Duration.ofMillis(100),
            )
        scheduler.startCleanup()
        try {
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline && present(old) > 0) Thread.sleep(100)
            assertEquals(0L, present(old))
        } finally {
            scheduler.stopCleanup()
        }
    }
}
