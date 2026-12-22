package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.RabbitMqOutboxSender
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.vertx.core.json.Json
import jakarta.inject.Inject
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Optional
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Wire fidelity, connection naming and broker I/O limits against the real RabbitMQ (through TestRabbitProxy),
 * a disposable exchange and a disposable schema. The confirm timeout in this profile is 3 seconds.
 */
@QuarkusTest
@TestProfile(OutboxBrokerTestProfile::class)
class OutboxBrokerHardeningTest {
    @Inject lateinit var relay: OutboxRelay

    @Inject lateinit var publisher: DomainEventPublisher

    @Inject lateinit var support: OutboxTestSupport

    private val confirmTimeout = Duration.ofSeconds(3)
    private lateinit var probe: BrokerProbe
    private val eventIds = mutableListOf<UUID>()
    private val decimalReader = ObjectMapper().reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    @BeforeEach
    fun setUp() {
        restartProxy()
        probe = BrokerProbe(ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java))
    }

    @AfterEach
    fun tearDown() {
        // setUp may have stopped before the probe existed. The rows must go either way, or the next test drains them.
        runAllCleanups(
            { restartProxy() },
            { if (::probe.isInitialized) probe.close() },
            { support.deleteOutbox(eventIds) },
        )
    }

    /** A fresh proxy drops every connection, so the next send connects from scratch. */
    private fun restartProxy() {
        val port = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.port", Int::class.java)
        TestRabbitProxy.stop()
        TestRabbitProxy.start(port)
    }

    private fun record(payload: Any = mapOf("k" to "v")): EventEnvelope<*> {
        val envelope = EventEnvelope(eventType = "user.status.changed", source = "identity-service", payload = payload)
        QuarkusTransaction.requiringNew().run { publisher.publish(envelope) }
        eventIds += envelope.eventId
        return envelope
    }

    @Test
    fun relayedJsonKeepsDecimalsAndTemporalValuesExactlyAsTheUnchangedSerializerWrites() {
        val payload =
            mapOf(
                "amount" to BigDecimal("0.1234567890123456789"),
                "nested" to
                    mapOf(
                        "rate" to BigDecimal("12345678901234567890.123456789"),
                        "list" to listOf(BigDecimal("1.50"), 2, BigInteger("123456789012345678901234567890")),
                        "whole" to 3L,
                    ),
                "date" to LocalDate.of(2026, 1, 2),
                "at" to Instant.parse("2026-01-02T03:04:05.123456Z"),
                "invoiceId" to UUID.randomUUID(),
            )
        val envelope = record(payload)

        assertTrue(relay.drain() >= 1)

        val received = probe.receive(envelope.eventId).single()
        // What the direct publisher would have put on the wire for the same event
        val expected =
            Json.encode(
                EventEnvelope(
                    envelope.eventId,
                    "user.status.changed",
                    envelope.occurredAt.truncatedTo(ChronoUnit.MICROS),
                    "1.0",
                    "identity-service",
                    null,
                    payload,
                ),
            )
        assertEquals(
            decimalReader.readTree(expected),
            received.json,
            "same JSON as the direct serializer, numbers compared as exact decimals",
        )
        assertTrue(received.body.contains("0.1234567890123456789"), "no double rounding: ${received.body}")
        assertTrue(received.body.contains("12345678901234567890.123456789"))
        assertTrue(received.body.contains("123456789012345678901234567890"))
        assertTrue(received.body.contains("1.50"), "scale is kept")
        assertTrue(
            received.body.contains("\"date\":\"2026-01-02\"") && received.body.contains("2026-01-02T03:04:05.123456Z"),
            "temporal values: ${received.body}",
        )
    }

    private fun connectionNames(): Set<String> {
        val auth = Base64.getEncoder().encodeToString("admin_user:AdminPassword123".toByteArray())
        val request = HttpRequest.newBuilder(URI("http://localhost:15672/api/connections")).header("Authorization", "Basic $auth").build()
        val body = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).body()
        return ObjectMapper().readTree(body).mapNotNull { it["user_provided_name"]?.asText() }.toSet()
    }

    private fun awaitConnectionName(name: String): Boolean {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (name in connectionNames()) return true
            Thread.sleep(500)
        }
        return false
    }

    private fun senderNamed(clientName: String): RabbitMqOutboxSender {
        val config = ConfigProvider.getConfig()

        fun <T> value(
            key: String,
            type: Class<T>,
        ) = config.getValue("dpp.outbox.rabbitmq.$key", type)
        return RabbitMqOutboxSender(
            value("host", String::class.java),
            value("port", Int::class.javaObjectType),
            value("username", String::class.java),
            value("password", String::class.java),
            value("exchange", String::class.java),
            Optional.of(clientName),
            "unused-application-name",
            confirmTimeout,
        )
    }

    @Test
    fun configuredClientNameIsTheAmqpConnectionName() {
        val name = "dpp-outbox-test-${UUID.randomUUID()}"
        val sender = senderNamed(name)
        try {
            sender.send(EventEnvelope(eventType = "user.status.changed", source = "s", payload = mapOf("k" to "v"))).get()
            assertTrue(awaitConnectionName(name), "broker lists a connection named $name")
        } finally {
            sender.close()
        }
    }

    @Test
    fun defaultClientNameComesFromTheApplicationName() {
        val application = ConfigProvider.getConfig().getOptionalValue("quarkus.application.name", String::class.java).orElse("dpp-outbox")
        val expected = "$application-outbox"
        record()

        assertTrue(relay.drain() >= 1)

        assertFalse(expected.contains("\${"), "the default expression was expanded")
        assertTrue(awaitConnectionName(expected), "broker lists a connection named $expected, has ${connectionNames()}")
    }

    /** Observed: the AMQP client gives up on an unanswered handshake after half of the configured handshake timeout. */
    @Test
    fun brokerThatNeverAnswersFailsTheConnectWithinTheHandshakeTimeoutAndLeavesTheRowPending() {
        val envelope = record()
        TestRabbitProxy.stall()

        val started = System.nanoTime()
        assertEquals(0, relay.drain())
        val elapsed = Duration.ofNanos(System.nanoTime() - started)

        assertTrue(elapsed > Duration.ofSeconds(1), "it did wait for an answer, was $elapsed")
        assertTrue(elapsed < confirmTimeout.plusSeconds(1), "and gave up within the handshake timeout, was $elapsed")
        val row = support.row(envelope.eventId)
        assertEquals(false, row[0])
        assertEquals(1, (row[1] as Number).toInt())
        assertTrue(row[2] != null)
    }

    /**
     * Observed with a 3 second confirm timeout: about 7 seconds. waitForConfirmsOrDie times out after 3 seconds
     * and then closes the channel, which waits for the channel RPC timeout (the sender sets it to the confirm
     * timeout, amqp-client 5.35.0); retiring the connection adds up to 1 more second. The confirm timeout alone
     * is not the bound.
     */
    @Test
    fun brokerThatStopsAnsweringAfterConnectingHoldsTheRowForTheConfirmTimeoutPlusTheChannelAndConnectionCloseWaits() {
        record()
        assertEquals(1, relay.drain(), "warm connection")
        val second = record()
        TestRabbitProxy.stall()

        val started = System.nanoTime()
        assertEquals(0, relay.drain())
        val elapsed = Duration.ofNanos(System.nanoTime() - started)

        assertTrue(elapsed >= confirmTimeout, "waited for the confirmation, was $elapsed")
        val confirmAndClose = confirmTimeout.multipliedBy(2)
        assertTrue(elapsed >= confirmAndClose, "the channel close wait comes on top of the confirm timeout, was $elapsed")
        assertTrue(
            elapsed < confirmAndClose.plusSeconds(1 + 3),
            "but it is bounded by confirm + channel shutdown + connection close, was $elapsed",
        )
        assertEquals(false, support.row(second.eventId)[0])
    }

    /**
     * Each step is answered inside its own timeout, so no timeout fires, yet connect, handshake, channel open,
     * confirm mode and the confirmation add up. The row lock and its database connection are held for all of it.
     * The 3 second confirm timeout is therefore not a bound on how long a row stays locked.
     */
    @Test
    fun slowButAnsweringBrokerKeepsTheRowLockedForSeveralTimesTheConfirmTimeout() {
        val envelope = record()
        TestRabbitProxy.delayReplies(1_200)
        val drained = AtomicInteger(-1)
        val started = System.nanoTime()
        val thread = Thread { drained.set(relay.drain()) }.apply { start() }

        Thread.sleep(confirmTimeout.plusSeconds(1).toMillis())
        assertTrue(thread.isAlive, "still sending after the confirm timeout has passed")
        val unlockedWhileSending =
            support.count(
                "select count(*) from (select id from outbox_events where event_id = ?1 for update skip locked) s",
                envelope.eventId,
            )
        assertEquals(0L, unlockedWhileSending, "the row stays locked while the send is in progress")

        thread.join(60_000)
        val elapsed = Duration.ofNanos(System.nanoTime() - started)
        assertEquals(1, drained.get())
        assertTrue(elapsed > confirmTimeout.multipliedBy(2), "the lock outlasted twice the confirm timeout, was $elapsed")
        assertEquals(true, support.row(envelope.eventId)[0])
    }
}
