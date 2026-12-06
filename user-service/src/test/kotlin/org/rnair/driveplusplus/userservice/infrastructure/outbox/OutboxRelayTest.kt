package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Handler
import java.util.logging.Level
import java.util.logging.LogRecord
import java.util.logging.Logger

internal class RecordingSender(
    private val delayMs: Long = 0,
    private val failure: Throwable? = null,
) : OutboxSender {
    val sent = CopyOnWriteArrayList<EventEnvelope<*>>()
    private val active = ConcurrentHashMap<UUID, AtomicInteger>()
    val maxConcurrentPerEvent = AtomicInteger()
    val maxConcurrentSends = AtomicInteger()
    private val inFlight = AtomicInteger()

    override fun send(envelope: EventEnvelope<*>): CompletableFuture<Void> {
        val now = active.computeIfAbsent(envelope.eventId) { AtomicInteger() }.incrementAndGet()
        maxConcurrentPerEvent.accumulateAndGet(now) { a, b -> maxOf(a, b) }
        maxConcurrentSends.accumulateAndGet(inFlight.incrementAndGet()) { a, b -> maxOf(a, b) }
        try {
            if (delayMs > 0) Thread.sleep(delayMs)
            sent += envelope
        } finally {
            active.getValue(envelope.eventId).decrementAndGet()
            inFlight.decrementAndGet()
        }
        return if (failure == null) CompletableFuture.completedFuture(null) else CompletableFuture.failedFuture(failure)
    }
}

/** Starts a separate test application and schema so fake senders only see this test's rows. */
@QuarkusTest
@TestProfile(OutboxRelayTestProfile::class)
class OutboxRelayTest {
    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var publisher: DomainEventPublisher

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var em: EntityManager

    @Inject lateinit var support: OutboxTestSupport

    private val eventIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanUp() = support.deleteOutbox(eventIds)

    private fun relay(
        sender: OutboxSender,
        repo: OutboxRepository = repository,
        batch: Int = 50,
    ) = OutboxRelay(repo, sender, SendEveryEvent(), mapper, Duration.ofSeconds(5), batch, Duration.ZERO, Duration.ZERO)

    private fun record(
        count: Int,
        payload: (UUID) -> Map<String, Any> = { mapOf("userId" to it.toString()) },
    ): List<UUID> {
        val envelopes =
            (1..count).map {
                EventEnvelope(eventType = "user.status.changed", source = "identity-service", payload = payload(UUID.randomUUID()))
            }
        QuarkusTransaction.requiringNew().run { envelopes.forEach(publisher::publish) }
        eventIds += envelopes.map { it.eventId }
        return envelopes.map { it.eventId }
    }

    @Test
    fun concurrentRelaysDispatchEachRowExactlyOnce() {
        val ids = record(40)
        val sender = RecordingSender(delayMs = 15)
        val pool = Executors.newFixedThreadPool(4)

        val confirmed =
            (1..4)
                .map {
                    pool.submit<Int> {
                        generateSequence { relay(sender, batch = 5).drain() }.takeWhile { it > 0 }.sum()
                    }
                }.sumOf { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()

        val sentOwn = sender.sent.map { it.eventId }.filter { it in ids }
        assertEquals(ids.toSet(), sentOwn.toSet(), "every row was dispatched")
        assertEquals(ids.size, sentOwn.size, "no row was dispatched twice")
        assertTrue(sender.maxConcurrentSends.get() > 1, "relays actually overlapped")
        assertEquals(1, sender.maxConcurrentPerEvent.get(), "no row was in flight in two relays at once")
        assertTrue(confirmed >= ids.size)
        ids.forEach { assertEquals(true, support.row(it)[0]) }
    }

    @Test
    fun confirmationLostBeforeCommitRepeatsDeliveryWithSameEventIdAndPayload() {
        val id =
            record(1, payload = {
                mapOf(
                    "studentId" to it.toString(),
                    "email" to "a@example.com",
                    "firstName" to "Sam",
                    "lastName" to "Student",
                )
            }).single()
        val sender = RecordingSender()
        var failures = 1
        val losesCommitOnce =
            object : OutboxRepository(em) {
                override fun markPublished(id: Long) {
                    if (failures-- > 0) error("connection lost before commit")
                    super.markPublished(id)
                }
            }

        assertThrows<IllegalStateException> { relay(sender, losesCommitOnce).drain() }
        assertEquals(false, support.row(id)[0], "row stays pending after the interrupted confirmation")

        assertEquals(1, relay(sender, losesCommitOnce).drain())

        val copies = sender.sent.filter { it.eventId == id }
        assertEquals(2, copies.size)
        assertEquals(copies[0], copies[1], "the repeat carries the same event ID, timestamp and payload")
        assertEquals(true, support.row(id)[0])
    }

    @Test
    fun failedSendKeepsRowPendingAndRecordsOnlyTheExceptionClass() {
        val email = "secret-${UUID.randomUUID()}@example.com"
        val id =
            record(1, payload = {
                mapOf("studentId" to it.toString(), "email" to email, "firstName" to "Hidden", "lastName" to "Person")
            }).single()
        val messages = CopyOnWriteArrayList<String>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    messages += (record.message ?: "") + (record.parameters?.joinToString(" ") ?: "") + (record.thrown?.toString() ?: "")
                }

                override fun flush() {}

                override fun close() {}
            }
        val root = Logger.getLogger("")
        root.addHandler(handler)
        try {
            val failing = RecordingSender(failure = IllegalStateException("broker rejected body containing $email"))
            assertEquals(0, relay(failing).drain())
            assertEquals(1, relay(RecordingSender()).drain())
        } finally {
            root.removeHandler(handler)
        }

        assertTrue(messages.any { it.contains(id.toString()) }, "relay logged the event id")
        assertFalse(messages.any { it.contains(email) || it.contains("Hidden") }, "no payload data in logs")
        val row = support.row(id)
        assertEquals(true, row[0])
        assertEquals(2, (row[1] as Number).toInt(), "failed attempt then successful attempt")
        assertEquals(null, row[2], "error cleared after success")
    }

    @Test
    fun failureRecordedWithClassNameOnly() {
        val id = record(1).single()

        relay(RecordingSender(failure = IllegalStateException("contains payload text"))).drain()

        val row = support.row(id)
        assertEquals(false, row[0])
        assertEquals("IllegalStateException", row[2])
    }
}
