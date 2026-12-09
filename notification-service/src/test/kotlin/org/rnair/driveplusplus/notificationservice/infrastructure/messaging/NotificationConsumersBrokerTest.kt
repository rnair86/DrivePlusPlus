package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.smallrye.common.annotation.Identifier
import io.vertx.core.json.Json
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentStatus
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import org.rnair.driveplusplus.notificationservice.infrastructure.sender.LoggingEmailSender
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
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
    lateinit var objectMapper: ObjectMapper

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
        val batchId = BatchId(UUID.fromString("00000000-0000-0000-0000-00000000d310"))
        val batch =
            ClassBatch(
                id = batchId,
                courseId = CourseId(UUID.randomUUID()),
                instructorId = instructorId,
                startDate = LocalDate.of(2026, 11, 2),
                endDate = LocalDate.of(2026, 12, 11),
            )
        val sessions = StoredSessions()
        val enrollments = ActiveStudents(batchId, listOf(studentId, studentId))
        val relay = RelayingPublisher(publisher)
        val schedule = ScheduleSessionUseCase(StoredBatches(batch), sessions, enrollments, relay)
        val reschedule = RescheduleSessionUseCase(StoredBatches(batch), sessions, enrollments, relay)
        val cancel = CancelSessionUseCase(StoredBatches(batch), sessions, enrollments, relay)
        val sentBefore = loggingEmailSender.delivered.size

        val session =
            schedule.execute(batchId, LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        reschedule.execute(session.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
        cancel.execute(session.id)

        val scheduled = relay.sent.single { it.eventType == "class.session.scheduled" }
        val rescheduled = relay.sent.single { it.eventType == "class.session.rescheduled" }
        val cancelled = relay.sent.single { it.eventType == "class.session.cancelled" }
        val recipients = listOf(studentId, instructorId).sortedBy { it.toString() }.map { it.toString() }
        listOf(
            scheduled to "CLASS_SESSION_SCHEDULED",
            rescheduled to "CLASS_SESSION_RESCHEDULED",
            cancelled to "CLASS_SESSION_CANCELLED",
        ).forEach { (envelope, notificationType) ->
            awaitRows(
                listOf("$notificationType:SENT", "$notificationType:SENT"),
                "SELECT event_type || ':' || status FROM notification_log WHERE source_event_id = ?1 ORDER BY user_id",
                envelope.eventId,
            )
            assertEquals(
                recipients,
                query(
                    "SELECT user_id::text FROM notification_log WHERE source_event_id = ?1 ORDER BY user_id",
                    envelope.eventId,
                ),
            )
        }
        awaitDelivered(sentBefore + 6)
        val sent = loggingEmailSender.delivered.drop(sentBefore)
        val address = "student@example.test"
        assertEquals(
            listOf("Class scheduled", "Class scheduled"),
            sent.filter { it.subject == "Class scheduled" }.map { it.subject },
        )
        assertEquals(
            List(2) {
                rendered(
                    "Hi $address, a class is scheduled for {{sessionDate}} from {{startTime}} to {{endTime}}.",
                    scheduled.payload as Any,
                    address,
                )
            },
            sent.filter { it.subject == "Class scheduled" }.map { it.body },
        )
        assertEquals(
            List(2) {
                rendered(
                    "Hi $address, a class moved from {{oldDate}} {{oldStartTime}}-{{oldEndTime}} to {{newDate}} {{newStartTime}}-{{newEndTime}}.",
                    rescheduled.payload as Any,
                    address,
                )
            },
            sent.filter { it.subject == "Class rescheduled" }.map { it.body },
        )
        assertEquals(
            List(2) {
                rendered(
                    "Hi $address, the class on {{sessionDate}} from {{startTime}} to {{endTime}} was cancelled.",
                    cancelled.payload as Any,
                    address,
                )
            },
            sent.filter { it.subject == "Class cancelled" }.map { it.body },
        )
        assertFalse(sent.any { "{{" in it.body })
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
                        "sessionDate" to "2026-11-03",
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

    private fun rendered(
        template: String,
        payload: Any,
        address: String,
    ): String {
        val fields = objectMapper.valueToTree<JsonNode>(payload)
        val withRecipient = template.replace("{{recipient}}", address)
        return fields.properties().fold(withRecipient) { text, (name, value) ->
            if (!value.isValueNode || value.isNull) text else text.replace("{{$name}}", value.asText())
        }
    }

    private fun awaitDelivered(size: Int) {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        while (loggingEmailSender.delivered.size < size && System.nanoTime() < deadline) Thread.sleep(100)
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

private class RelayingPublisher(
    private val delegate: DomainEventPublisher,
) : DomainEventPublisher {
    val sent = mutableListOf<EventEnvelope<*>>()

    override fun publish(envelope: EventEnvelope<*>) {
        sent += envelope
        delegate.publish(envelope)
    }
}

private class StoredBatches(
    private val batch: ClassBatch,
) : ClassBatchRepository {
    override fun save(batch: ClassBatch) = batch

    override fun findByBatchId(id: BatchId) = batch.takeIf { it.id == id }

    override fun findByIdForUpdate(id: BatchId) = findByBatchId(id)

    override fun list(
        courseId: CourseId?,
        instructorId: UUID?,
        status: BatchStatus?,
        page: PageRequest,
    ) = PageResult(emptyList<ClassBatch>(), page.page, page.size, 0)
}

private class StoredSessions : ClassSessionRepository {
    private val rows = mutableMapOf<SessionId, ClassSession>()

    override fun save(session: ClassSession): ClassSession {
        rows[session.id] = session
        return session
    }

    override fun findBySessionId(id: SessionId) = rows[id]

    override fun listByBatch(batchId: BatchId) = rows.values.filter { it.batchId == batchId }
}

private class ActiveStudents(
    private val batchId: BatchId,
    private val studentIds: List<UUID>,
) : EnrollmentRepository {
    override fun save(enrollment: Enrollment) = enrollment

    override fun countActiveForBatch(batchId: BatchId) = if (batchId == this.batchId) studentIds.distinct().size.toLong() else 0

    override fun listActiveStudentIds(batchId: BatchId) = if (batchId == this.batchId) studentIds else emptyList()

    override fun existsActive(
        studentId: UUID,
        batchId: BatchId,
    ) = false

    override fun findByEnrollmentId(id: EnrollmentId) = null

    override fun listByStudent(studentId: UUID) = emptyList<Enrollment>()

    override fun updateStatus(
        id: EnrollmentId,
        status: EnrollmentStatus,
    ) = Unit
}
