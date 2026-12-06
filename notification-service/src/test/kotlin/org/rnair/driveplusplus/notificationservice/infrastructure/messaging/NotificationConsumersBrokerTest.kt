package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.smallrye.common.annotation.Identifier
import io.vertx.core.json.Json
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class NotificationConsumersBrokerTest {
    @Inject
    lateinit var publisher: DomainEventPublisher

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    @field:Identifier("class-events")
    lateinit var classEvents: SettlementProbe

    @Test
    fun runsInADisposableSchema() = assertEquals(listOf(true), query("SELECT current_schema() LIKE 'dpp_test_%'").map { it.toBoolean() })

    @Test
    fun userEventsFromTheOutboxRelayAreNotified() {
        val registered = event("user.student.registered")
        val envelope = registered.copy(payload = registered.payload + ("email" to "student@example.test"))

        DisposableInfrastructureResource.publishAsOutboxRelay(envelope)

        awaitNotification(envelope, "STUDENT_REGISTERED")
    }

    @Test
    fun anUnmappedClassEventIsAcknowledgedWithoutANotification() {
        val unmapped = event("course.enrollment.created")

        publisher.publish(unmapped)

        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (unmapped.eventType !in classEvents.acknowledged && System.nanoTime() < deadline) Thread.sleep(100)
        assertEquals(true, unmapped.eventType in classEvents.acknowledged)
        assertEquals(emptyList<String>(), classEvents.rejected)
        assertEquals(0L, DisposableInfrastructureResource.deadLettered())
        assertEquals(emptyList<String>(), query("SELECT status FROM notification_log WHERE source_event_id = ?1", unmapped.eventId))
    }

    @Test
    fun aClassQueueMessageIsDecodedAndDispatched() = publishAndAwait("payment.overdue", "PAYMENT_OVERDUE")

    @Test
    fun appointmentEventsAreNotified() = publishAndAwait("appointment.created", "APPOINTMENT_CREATED")

    @Test
    fun testEventsAreNotified() = publishAndAwait("test.scheduled", "TEST_SCHEDULED")

    @Test
    fun paymentEventsAreNotified() = publishAndAwait("payment.received", "PAYMENT_RECEIVED")

    @Test
    fun decodingKeepsEveryEnvelopeField() {
        val sent = event("test.scheduled").copy(correlationId = "correlation-1")

        val received = JsonObject(Json.encode(sent)).mapTo(DomainEventEnvelope::class.java)

        assertEquals(
            listOf(sent.eventId, sent.eventType, sent.occurredAt, sent.version, sent.source, sent.correlationId),
            received.run { listOf(eventId, eventType, occurredAt, version, source, correlationId) },
        )
    }

    @Test
    fun aRevisionedPreferenceUpdateReachesTheCache() {
        val userId = UUID.randomUUID()

        publisher.publish(preferenceUpdate(userId, mapOf("revision" to 3)))

        awaitRows(listOf("false:3"), CACHE_ROW, userId)
    }

    @Test
    fun aLegacyPreferenceUpdateIsStoredAsRevisionZero() {
        val userId = UUID.randomUUID()

        publisher.publish(preferenceUpdate(userId, emptyMap()))

        awaitRows(listOf("false:0"), CACHE_ROW, userId)
    }

    private fun publishAndAwait(
        routingKey: String,
        notificationType: String,
    ) {
        val envelope = event(routingKey)
        publisher.publish(envelope)
        awaitNotification(envelope, notificationType)
    }

    private fun event(eventType: String) =
        EventEnvelope(eventType = eventType, source = "broker-test", payload = mapOf<String, Any>("studentId" to UUID.randomUUID()))

    private fun preferenceUpdate(
        userId: UUID,
        revision: Map<String, Any>,
    ) = EventEnvelope(
        eventType = "preference.updated",
        source = "notification-preference-service",
        payload = mapOf("userId" to userId, "eventType" to "PAYMENT_DUE", "channel" to "EMAIL", "enabled" to false) + revision,
    )

    private fun awaitNotification(
        envelope: EventEnvelope<*>,
        notificationType: String,
    ) = awaitRows(
        listOf("$notificationType:SENT"),
        "SELECT event_type || ':' || status FROM notification_log WHERE source_event_id = ?1",
        envelope.eventId,
    )

    private fun query(
        sql: String,
        vararg parameters: Any,
    ): List<String> =
        QuarkusTransaction.requiringNew().call {
            val query = entityManager.createNativeQuery(sql)
            parameters.forEachIndexed { index, value -> query.setParameter(index + 1, value) }
            query.resultList.map { it.toString() }
        }

    private fun awaitRows(
        expected: List<String>,
        sql: String,
        vararg parameters: Any,
    ) {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        var actual = query(sql, *parameters)
        while (actual != expected && System.nanoTime() < deadline) {
            Thread.sleep(200)
            actual = query(sql, *parameters)
        }
        assertEquals(expected, actual, "dead-lettered messages: ${DisposableInfrastructureResource.deadLettered()}")
    }

    private companion object {
        const val CACHE_ROW = "SELECT enabled || ':' || revision FROM preference_cache WHERE user_id = ?1"
    }
}
