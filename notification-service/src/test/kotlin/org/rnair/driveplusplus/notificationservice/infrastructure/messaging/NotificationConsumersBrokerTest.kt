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
import org.rnair.driveplusplus.notificationservice.infrastructure.lookup.StubRecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.infrastructure.sender.LoggedEmail
import org.rnair.driveplusplus.notificationservice.infrastructure.sender.LoggingEmailSender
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

    @Inject
    lateinit var loggingEmailSender: LoggingEmailSender

    @Inject
    lateinit var emailLookup: StubRecipientEmailLookup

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
    fun classSessionChangesNotifyTheRecordedRoster() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d311")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d312")
        val studentAddress = "student@example.test"
        val instructorAddress = "instructor@example.test"
        emailLookup.addresses[studentId] = studentAddress
        emailLookup.addresses[instructorId] = instructorAddress
        val sentBefore = loggingEmailSender.delivered.size
        val recipients = listOf(studentId, instructorId).sortedBy { it.toString() }.map { it.toString() }

        listOf(
            "class.session.scheduled" to "CLASS_SESSION_SCHEDULED",
            "class.session.rescheduled" to "CLASS_SESSION_RESCHEDULED",
            "class.session.cancelled" to "CLASS_SESSION_CANCELLED",
        ).forEach { (eventType, notificationType) ->
            val fixture = JsonObject(javaClass.getResource("/events/$eventType.json")!!.readText())
            // The shared contract fixtures use fixed past dates; a session that has already started expires instead of sending.
            val fixturePayload = fixture.getJsonObject("payload")
            for (dateField in listOf("sessionDate", "newDate", "oldDate")) {
                fixturePayload.getString(dateField)?.let {
                    fixturePayload.put(
                        dateField,
                        java.time.LocalDate
                            .parse(it)
                            .plusYears(1)
                            .toString(),
                    )
                }
            }
            fixture.put("eventId", UUID.randomUUID().toString())
            val eventId = UUID.fromString(fixture.getString("eventId"))
            DisposableInfrastructureResource.publishRawAsOutboxRelay(eventType, fixture.encode().toByteArray())
            awaitRows(
                listOf("$notificationType:SENT", "$notificationType:SENT"),
                "SELECT event_type || ':' || status FROM notification_log WHERE source_event_id = ?1 ORDER BY user_id",
                eventId,
            )
            assertEquals(
                recipients,
                query(
                    "SELECT user_id::text FROM notification_log WHERE source_event_id = ?1 ORDER BY user_id",
                    eventId,
                ),
            )
        }
        val scheduledBody = "Hi %s, a class is scheduled for 2027-11-03 from 09:00:00 to 11:00:00."
        val rescheduledBody = "Hi %s, a class moved from 2027-11-03 09:00:00-11:00:00 to 2027-11-10 13:00:00-15:00:00."
        val cancelledBody = "Hi %s, the class on 2027-11-10 from 13:00:00 to 15:00:00 was cancelled."
        awaitDelivered(
            sentBefore,
            listOf(studentAddress, instructorAddress)
                .flatMap { address ->
                    listOf(
                        LoggedEmail(address, "Class scheduled", scheduledBody.format(address)),
                        LoggedEmail(address, "Class rescheduled", rescheduledBody.format(address)),
                        LoggedEmail(address, "Class cancelled", cancelledBody.format(address)),
                    )
                }.sortedWith(compareBy({ it.subject }, { it.to })),
        )
    }

    @Test
    fun aClassSessionWithoutARosterIsAcknowledgedWithoutANotification() {
        val envelope =
            EventEnvelope(
                eventType = "class.session.scheduled",
                source = "course-service",
                payload = mapOf("sessionId" to UUID.randomUUID(), "batchId" to UUID.randomUUID()),
            )
        publisher.publish(envelope)

        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (envelope.eventId.toString() !in classEvents.acknowledgedEventIds && System.nanoTime() < deadline) Thread.sleep(100)
        assertEquals(true, envelope.eventId.toString() in classEvents.acknowledgedEventIds)
        assertEquals(emptyList<String>(), classEvents.rejected)
        assertEquals(0L, DisposableInfrastructureResource.deadLettered())
        assertEquals(emptyList<String>(), query("SELECT status FROM notification_log WHERE source_event_id = ?1", envelope.eventId))
    }

    @Test
    fun aClassSessionOptOutSuppressesOnlyThatRecipient() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d321")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d322")
        publisher.publish(
            EventEnvelope(
                eventType = "preference.updated",
                source = "notification-preference-service",
                payload =
                    mapOf(
                        "userId" to studentId,
                        "eventType" to "CLASS_SESSION_CANCELLED",
                        "channel" to "EMAIL",
                        "enabled" to false,
                        "revision" to 1,
                    ),
            ),
        )
        awaitRows(listOf("false:1"), CACHE_ROW, studentId)
        val envelope =
            EventEnvelope(
                eventType = "class.session.cancelled",
                source = "course-service",
                payload =
                    mapOf(
                        "sessionId" to UUID.randomUUID(),
                        "batchId" to UUID.randomUUID(),
                        "recipientIds" to listOf(studentId.toString(), instructorId.toString()),
                        "sessionDate" to "2027-11-03",
                        "startTime" to "09:00",
                        "endTime" to "11:00",
                    ),
            )

        publisher.publish(envelope)

        val expected =
            listOf(studentId, instructorId)
                .sortedBy { it.toString() }
                .map { id ->
                    val status = if (id == studentId) "SUPPRESSED_BY_PREFERENCE" else "SENT"
                    "$id:$status"
                }
        awaitRows(
            expected,
            "SELECT user_id || ':' || status FROM notification_log WHERE source_event_id = ?1 ORDER BY user_id",
            envelope.eventId,
        )
    }

    @Test
    fun anUnmappedClassEventIsAcknowledgedWithoutANotification() {
        val unmapped = event("course.enrollment.created")

        publisher.publish(unmapped)

        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (unmapped.eventId.toString() !in classEvents.acknowledgedEventIds && System.nanoTime() < deadline) {
            Thread.sleep(100)
        }
        assertEquals(true, unmapped.eventId.toString() in classEvents.acknowledgedEventIds)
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

    private fun awaitDelivered(
        before: Int,
        expected: List<LoggedEmail>,
    ) {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        var actual = loggingEmailSender.delivered.drop(before).sortedWith(compareBy({ it.subject }, { it.to }))
        while (actual != expected && System.nanoTime() < deadline) {
            Thread.sleep(100)
            actual = loggingEmailSender.delivered.drop(before).sortedWith(compareBy({ it.subject }, { it.to }))
        }
        assertEquals(expected, actual)
    }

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
