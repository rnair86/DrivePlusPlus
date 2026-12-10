package org.rnair.driveplusplus.courseservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.arc.Arc
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.CreateClassBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.infrastructure.repository.PanacheCourseRepository
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CourseOutboxIntegrationTest {
    @Inject lateinit var entityManager: EntityManager

    @Inject lateinit var courses: PanacheCourseRepository

    @Inject lateinit var createBatch: CreateClassBatchUseCase

    @Inject lateinit var enroll: EnrollStudentUseCase

    @Inject lateinit var withdraw: WithdrawEnrollmentUseCase

    @Inject lateinit var schedule: ScheduleSessionUseCase

    @Inject lateinit var reschedule: RescheduleSessionUseCase

    @Inject lateinit var cancel: CancelSessionUseCase

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun committedOperationsStoreEventsAndRolledBackOnesStoreNone() {
        val fixture = Fixture()
        val batchId = committed { createBatch.execute(fixture.courseId, fixture.instructorId, BATCH_START, BATCH_END, 8).id.value }
        assertEquals(listOf("class.batch.created"), types("batchId", batchId))
        assertNull(publishedAtEvent(eventId("batchId", batchId, "class.batch.created")))

        val enrollmentId = committed { enroll.execute(fixture.studentId, BatchId(batchId)).id.value }
        assertEquals(listOf("course.enrollment.created"), types("enrollmentId", enrollmentId))

        val sessionId =
            committed {
                schedule.execute(BatchId(batchId), SESSION_DATE, LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1").id.value
            }
        assertEquals(listOf("class.session.scheduled"), types("sessionId", sessionId))

        committed {
            reschedule.execute(SessionId(sessionId), SESSION_DATE.plusDays(1), LocalTime.of(13, 0), LocalTime.of(15, 0))
            sessionId
        }
        assertEquals(listOf("class.session.scheduled", "class.session.rescheduled"), types("sessionId", sessionId))

        val cancelledSessionId =
            committed {
                schedule.execute(BatchId(batchId), SESSION_DATE.plusDays(2), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 2").id.value
            }
        committed {
            cancel.execute(SessionId(cancelledSessionId))
            cancelledSessionId
        }
        assertEquals(listOf("class.session.scheduled", "class.session.cancelled"), types("sessionId", cancelledSessionId))

        committed {
            withdraw.execute(EnrollmentId(enrollmentId))
            enrollmentId
        }
        assertEquals(
            listOf("course.enrollment.created", "course.enrollment.withdrawn"),
            types("enrollmentId", enrollmentId),
        )

        // Forced rollbacks: no business row and no outbox row for any operation.
        val rolledBackStudent = UUID.randomUUID()
        forcedRollback { enroll.execute(rolledBackStudent, BatchId(batchId)) }
        assertEquals(0, count("SELECT count(*) FROM enrollments WHERE student_id = ?1", rolledBackStudent))
        assertEquals(
            0,
            query("SELECT count(*) FROM outbox_events WHERE payload->>'studentId' = ?1", rolledBackStudent.toString()).single().toLong(),
        )

        val rolledBackBatchCourse = fixture.courseId
        val eventsBeforeBatchRollback = count("SELECT count(*) FROM outbox_events WHERE event_type = 'class.batch.created'")
        forcedRollback { createBatch.execute(rolledBackBatchCourse, fixture.instructorId, BATCH_START, BATCH_END, 8) }
        assertEquals(eventsBeforeBatchRollback, count("SELECT count(*) FROM outbox_events WHERE event_type = 'class.batch.created'"))
        assertEquals(1, count("SELECT count(*) FROM class_batches WHERE course_id = ?1", rolledBackBatchCourse.value))

        forcedRollback { schedule.execute(BatchId(batchId), SESSION_DATE, LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1") }
        assertEquals(
            listOf("class.session.scheduled", "class.session.rescheduled"),
            types("sessionId", sessionId),
        )

        val activeEnrollmentId = committed { enroll.execute(fixture.lateStudentId, BatchId(batchId)).id.value }
        forcedRollback { withdraw.execute(EnrollmentId(activeEnrollmentId)) }
        assertEquals("ACTIVE", status("SELECT status FROM enrollments WHERE id = ?1", activeEnrollmentId))
        assertEquals(listOf("course.enrollment.created"), types("enrollmentId", activeEnrollmentId))
    }

    @Test
    fun aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIdsAndRoster() {
        while (relay(sender).drain() > 0) {
        }
        purgeCourseQueue()
        val warmup = Fixture()
        val warmupBatch = committed { createBatch.execute(warmup.courseId, warmup.instructorId, BATCH_START, BATCH_END, 8).id.value }
        val warmupEvent = eventId("batchId", warmupBatch, "class.batch.created")
        assertTrue(relay(sender).drain() >= 1)
        val warmupDelivered = takeCourseMessages().any { json(it.body).get("eventId").asText() == warmupEvent.toString() }
        assertTrue(warmupDelivered)
        purgeCourseQueue()

        val fixture = Fixture()
        val batchId = committed { createBatch.execute(fixture.courseId, fixture.instructorId, BATCH_START, BATCH_END, 8).id.value }
        val enrollmentId = committed { enroll.execute(fixture.studentId, BatchId(batchId)).id.value }
        val sessionId =
            committed {
                schedule.execute(BatchId(batchId), SESSION_DATE, LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1").id.value
            }
        val expected =
            listOf(
                eventId("batchId", batchId, "class.batch.created"),
                eventId("enrollmentId", enrollmentId, "course.enrollment.created"),
                eventId("sessionId", sessionId, "class.session.scheduled"),
            )

        OutboxBrokerProxy.cut()
        var outageFailure: Throwable? = null
        try {
            QuarkusTransaction.requiringNew().run {
                enroll.execute(fixture.lateStudentId, BatchId(batchId))
                withdraw.execute(EnrollmentId(enrollmentId))
                reschedule.execute(SessionId(sessionId), SESSION_DATE.plusDays(1), LocalTime.of(13, 0), LocalTime.of(15, 0))
                cancel.execute(SessionId(sessionId))
            }
            assertEquals(0, relay(sender).drain())
        } catch (failure: Throwable) {
            outageFailure = failure
        } finally {
            try {
                OutboxBrokerProxy.start()
            } catch (restart: Throwable) {
                if (outageFailure == null) outageFailure = restart else outageFailure.addSuppressed(restart)
            }
        }
        if (outageFailure != null) throw outageFailure

        val allExpected =
            expected +
                listOf(
                    eventId("enrollmentId", enrollmentId, "course.enrollment.withdrawn"),
                    eventId("sessionId", sessionId, "class.session.rescheduled"),
                    eventId("sessionId", sessionId, "class.session.cancelled"),
                )
        allExpected.forEach { id ->
            assertNull(publishedAtEvent(id))
            assertEquals(id, UUID.fromString(query("SELECT event_id::text FROM outbox_events WHERE event_id = ?1", id).single()))
        }
        assertTrue(attempts(allExpected.first()) >= 1)

        val restarted = relay(sender)
        var published = 0
        while (published < allExpected.size) {
            val batch = restarted.drain()
            if (batch == 0) break
            published += batch
        }
        assertTrue(published >= allExpected.size)
        val deliveries = takeCourseMessages().associateBy { UUID.fromString(json(it.body).get("eventId").asText()) }
        allExpected.forEach { id -> assertContract(id, deliveries.getValue(id)) }

        // The scheduled payload kept the roster captured at scheduling time, without the student enrolled during the outage.
        val scheduled = json(deliveries.getValue(eventId("sessionId", sessionId, "class.session.scheduled")).body)
        val recipients = scheduled.get("payload").get("recipientIds").map { UUID.fromString(it.asText()) }
        assertEquals(listOf(fixture.studentId, fixture.instructorId), recipients)
    }

    @Test
    fun theOutboxPublisherIsTheOnlyCoursePublisher() {
        val publishers = Arc.container().select(DomainEventPublisher::class.java)
        assertTrue(publishers.isResolvable && !publishers.isAmbiguous)
        assertTrue(publisher is OutboxEventPublisher)
    }

    private inner class Fixture {
        val courseId = CourseId(UUID.randomUUID())
        val instructorId = UUID.randomUUID()
        val studentId = UUID.randomUUID()
        val lateStudentId = UUID.randomUUID()

        init {
            committed {
                courses.save(Course(courseId, "Theory", "Classroom theory", CourseType.THEORY, 12, BigDecimal("150.00")))
                courseId.value
            }
        }
    }

    private fun forcedRollback(work: () -> Unit) {
        val failed =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    work()
                    throw IllegalStateException("roll back")
                }
            }
        assertEquals("roll back", failed.exceptionOrNull()?.message)
    }

    private fun relay(sender: OutboxSender) =
        OutboxRelay(repository, sender, SendEveryEvent(), mapper, Duration.ofSeconds(5), 20, Duration.ZERO, Duration.ZERO)

    private fun committed(work: () -> UUID): UUID = QuarkusTransaction.requiringNew().call(work)

    private fun types(
        payloadKey: String,
        id: UUID,
    ): List<String> = query("SELECT event_type FROM outbox_events WHERE payload->>'$payloadKey' = ?1 ORDER BY id", id.toString())

    private fun eventId(
        payloadKey: String,
        id: UUID,
        type: String,
    ): UUID =
        UUID.fromString(
            query(
                "SELECT event_id::text FROM outbox_events WHERE payload->>'$payloadKey' = ?1 AND event_type = ?2 ORDER BY id LIMIT 1",
                id.toString(),
                type,
            ).single(),
        )

    private fun publishedAtEvent(eventId: UUID): String? =
        query("SELECT coalesce(published_at::text, '') FROM outbox_events WHERE event_id = ?1", eventId).single().ifEmpty { null }

    private fun attempts(eventId: UUID): Int =
        query("SELECT attempts::text FROM outbox_events WHERE event_id = ?1", eventId).single().toInt()

    private fun status(
        sql: String,
        id: UUID,
    ): String = query(sql, id).single()

    private fun count(
        sql: String,
        id: UUID,
    ): Long = query(sql, id).single().toLong()

    private fun count(sql: String): Long = query(sql).single().toLong()

    private fun query(
        sql: String,
        vararg parameters: Any,
    ): List<String> =
        QuarkusTransaction.requiringNew().call {
            val query = entityManager.createNativeQuery(sql)
            parameters.forEachIndexed { index, value -> query.setParameter(index + 1, value) }
            query.resultList.map { it.toString() }
        }

    private fun purgeCourseQueue() {
        courseChannel { it.queuePurge("${exchange()}.course") }
    }

    private fun exchange() = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java)

    private fun courseChannel(action: (com.rabbitmq.client.Channel) -> Unit) {
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }

    private fun takeCourseMessages(): List<Delivery> {
        val found = mutableListOf<Delivery>()
        courseChannel { channel ->
            var message = channel.basicGet("${exchange()}.course", true)
            while (message != null) {
                found += Delivery(message.envelope.routingKey, message.props.deliveryMode, String(message.body))
                message = channel.basicGet("${exchange()}.course", true)
            }
        }
        return found
    }

    private fun assertContract(
        eventId: UUID,
        delivery: Delivery,
    ) {
        val root = json(delivery.body)
        assertEquals(2, delivery.deliveryMode)
        val stored = query("SELECT event_type || '|' || source || '|' || version FROM outbox_events WHERE event_id = ?1", eventId).single()
        val storedType = stored.substringBefore('|')
        val storedSource = stored.substringAfter('|').substringBefore('|')
        val storedVersion = stored.substringAfterLast('|')
        assertEquals(storedType, delivery.routingKey)
        assertEquals(storedType, root.get("eventType").asText())
        assertEquals(storedSource, root.get("source").asText())
        assertEquals(storedVersion, root.get("version").asText())
        assertEquals(eventId.toString(), root.get("eventId").asText())
        val storedPayload = query("SELECT payload::text FROM outbox_events WHERE event_id = ?1", eventId).single()
        assertEquals(json(storedPayload), root.get("payload"))
        val payload = root.get("payload")
        val coursePrice = payload.get("coursePrice")
        if (coursePrice != null) {
            assertTrue(coursePrice.isNumber, delivery.body)
            assertEquals(2, coursePrice.decimalValue().scale(), delivery.body)
        }
        val occurred =
            query(
                "SELECT to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM outbox_events WHERE event_id = ?1",
                eventId,
            ).single()
        assertEquals(java.time.Instant.parse(occurred), java.time.Instant.parse(root.get("occurredAt").asText()))
        assertTrue(delivery.body.contains(eventId.toString()))
    }

    private fun json(body: String): com.fasterxml.jackson.databind.JsonNode =
        mapper
            .reader()
            .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .without(com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .readTree(body)

    private data class Delivery(
        val routingKey: String,
        val deliveryMode: Int,
        val body: String,
    )

    companion object {
        private val BATCH_START: LocalDate = LocalDate.of(2026, 11, 2)
        private val BATCH_END: LocalDate = LocalDate.of(2026, 12, 11)
        private val SESSION_DATE: LocalDate = LocalDate.of(2026, 11, 3)
    }
}
