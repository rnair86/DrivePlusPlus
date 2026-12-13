package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotPlannedException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentStatus
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import org.rnair.driveplusplus.courseservice.infrastructure.repository.PanacheClassBatchRepository
import org.rnair.driveplusplus.courseservice.infrastructure.repository.PanacheClassSessionRepository
import org.rnair.driveplusplus.courseservice.infrastructure.repository.PanacheCourseRepository
import org.rnair.driveplusplus.courseservice.infrastructure.repository.PanacheEnrollmentRepository
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@QuarkusTest
class SessionChangeRepositoryTest {
    @Inject
    lateinit var courses: PanacheCourseRepository

    @Inject
    lateinit var batches: PanacheClassBatchRepository

    @Inject
    lateinit var enrollments: PanacheEnrollmentRepository

    @Inject
    lateinit var sessions: PanacheClassSessionRepository

    // A plain recording publisher passed to manually built use cases. A CDI alternative here would
    // hijack DomainEventPublisher injection in every other Quarkus test in this module.
    private val events = RecordingEventPublisher()
    private val schedule: ScheduleSessionUseCase by lazy { ScheduleSessionUseCase(batches, sessions, enrollments, events) }
    private val reschedule: RescheduleSessionUseCase by lazy { RescheduleSessionUseCase(batches, sessions, enrollments, events) }
    private val cancel: CancelSessionUseCase by lazy { CancelSessionUseCase(batches, sessions, enrollments, events) }

    @Test
    @TestTransaction
    fun rescheduleAndCancelUpdateTheStoredSession() {
        events.sent.clear()
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004302")
        val activeStudentId = UUID.fromString("00000000-0000-0000-0000-000000004301")
        val course =
            courses.save(
                Course(
                    id = CourseId(UUID.randomUUID()),
                    title = "Roster",
                    description = "Roster",
                    courseType = CourseType.THEORY,
                    durationHours = 10,
                    price = BigDecimal("100.00"),
                ),
            )
        val batch =
            batches.save(
                ClassBatch(
                    id = BatchId(UUID.randomUUID()),
                    courseId = course.id,
                    instructorId = instructorId,
                    startDate = LocalDate.of(2026, 11, 2),
                    endDate = LocalDate.of(2026, 12, 11),
                ),
            )
        val withdrawn = enrollments.save(Enrollment.create(UUID.randomUUID(), batch.id))
        val completed = enrollments.save(Enrollment.create(UUID.randomUUID(), batch.id))
        enrollments.save(Enrollment.create(activeStudentId, batch.id))
        enrollments.updateStatus(withdrawn.id, EnrollmentStatus.WITHDRAWN)
        enrollments.updateStatus(completed.id, EnrollmentStatus.COMPLETED)

        val session =
            schedule.execute(batch.id, LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        val moved =
            reschedule.execute(batch.id, session.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
        cancel.execute(batch.id, session.id)

        val stored = sessions.listByBatch(batch.id).single()
        assertEquals(session.id, stored.id)
        assertEquals(moved.sessionDate, stored.sessionDate)
        assertEquals(LocalTime.of(13, 0), stored.startTime)
        assertEquals(LocalTime.of(15, 0), stored.endTime)
        assertEquals(SessionStatus.CANCELLED, stored.status)
        assertEquals(listOf(activeStudentId, instructorId), roster(events.sent[0]))
        assertEquals(listOf(activeStudentId, instructorId), roster(events.sent[1]))
        assertEquals(listOf(activeStudentId, instructorId), roster(events.sent[2]))
        assertEquals(
            listOf("class.session.scheduled", "class.session.rescheduled", "class.session.cancelled"),
            events.sent.map { it.eventType },
        )
    }

    @Test
    @TestTransaction
    fun cancelledAndHeldSessionsCannotBeRescheduledOrCancelledAgain() {
        events.sent.clear()
        val courseId = CourseId(UUID.randomUUID())
        courses.save(
            Course(courseId, "States", "States", CourseType.THEORY, 10, BigDecimal("100.00")),
        )
        val batch =
            batches.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    courseId,
                    UUID.randomUUID(),
                    LocalDate.of(2026, 11, 2),
                    LocalDate.of(2026, 12, 11),
                ),
            )
        val session =
            schedule.execute(batch.id, LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        cancel.execute(batch.id, session.id)

        assertThrows<SessionNotPlannedException> {
            reschedule.execute(batch.id, session.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
        }
        assertThrows<SessionNotPlannedException> { cancel.execute(batch.id, session.id) }

        val held =
            sessions.save(
                ClassSession(
                    SessionId(UUID.randomUUID()),
                    batch.id,
                    LocalDate.of(2026, 11, 4),
                    LocalTime.of(9, 0),
                    LocalTime.of(11, 0),
                    null,
                    SessionStatus.HELD,
                ),
            )
        assertThrows<SessionNotPlannedException> {
            reschedule.execute(batch.id, held.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
        }
        assertThrows<SessionNotPlannedException> { cancel.execute(batch.id, held.id) }

        val stored = sessions.findByBatchIdAndSessionId(batch.id, session.id)!!
        assertEquals(SessionStatus.CANCELLED, stored.status)
        assertEquals(LocalDate.of(2026, 11, 3), stored.sessionDate)
        assertEquals(LocalTime.of(9, 0), stored.startTime)
        assertEquals(SessionStatus.HELD, sessions.findByBatchIdAndSessionId(batch.id, held.id)?.status)
        assertEquals(
            listOf("class.session.scheduled", "class.session.cancelled"),
            events.sent.map { it.eventType },
        )
    }

    private fun roster(envelope: EventEnvelope<*>): List<UUID> =
        when (val payload = envelope.payload) {
            is SessionScheduledPayload -> payload.recipientIds
            is SessionRescheduledPayload -> payload.recipientIds
            is SessionCancelledPayload -> payload.recipientIds
            else -> error(envelope.eventType)
        }
}

class RecordingEventPublisher : DomainEventPublisher {
    val sent: MutableList<EventEnvelope<*>> = CopyOnWriteArrayList()

    override fun publish(envelope: EventEnvelope<*>) {
        sent += envelope
    }
}
