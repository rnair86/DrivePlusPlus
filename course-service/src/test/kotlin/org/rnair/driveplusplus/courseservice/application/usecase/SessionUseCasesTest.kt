package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InvalidSessionIntervalException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotPlannedException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionOutsideBatchRangeException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class SessionUseCasesTest {
    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        assertNoFrameworkAnnotations(
            ScheduleSessionUseCase::class.java,
            RescheduleSessionUseCase::class.java,
            CancelSessionUseCase::class.java,
            ListSessionsForBatchUseCase::class.java,
        )
    }

    @Test
    fun schedulesSessionAndPublishesScheduledEvent() {
        val batchId = BatchId(UUID.fromString("00000000-0000-0000-0000-000000004001"))
        val date = LocalDate.of(2026, 11, 3)
        val start = LocalTime.of(9, 0)
        val end = LocalTime.of(11, 0)
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000004101")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val envelope = slot<EventEnvelope<*>>()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()

        every { batchRepository.findByBatchId(batchId) } returns batch(batchId, instructorId)
        every { enrollmentRepository.listActiveStudentIds(batchId) } returns listOf(studentId, studentId)
        every { sessionRepository.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val saved =
            ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
                .execute(batchId, date, start, end, "Room 1")

        assertEquals(batchId, saved.batchId)
        assertEquals(date, saved.sessionDate)
        assertEquals(start, saved.startTime)
        assertEquals(end, saved.endTime)
        assertEquals("Room 1", saved.location)
        assertEquals(SessionStatus.PLANNED, saved.status)
        assertEquals("class.session.scheduled", envelope.captured.eventType)
        val payload = envelope.captured.payload as SessionScheduledPayload
        assertEquals(saved.id.value, payload.sessionId)
        assertEquals(batchId.value, payload.batchId)
        assertEquals(date, payload.sessionDate)
        assertEquals(start, payload.startTime)
        assertEquals(end, payload.endTime)
        assertEquals(listOf(studentId, instructorId), payload.recipientIds)
        verify(exactly = 1) { enrollmentRepository.listActiveStudentIds(batchId) }
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenSchedulingAgainstMissingBatch() {
        val batchId = BatchId(UUID.randomUUID())
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { batchRepository.findByBatchId(batchId) } returns null

        assertThrows<BatchNotFoundException> {
            ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher).execute(
                batchId,
                LocalDate.of(2026, 11, 3),
                LocalTime.of(9, 0),
                LocalTime.of(11, 0),
                null,
            )
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun schedulesSessionOnEitherBatchBoundaryDate() {
        val batchId = BatchId(UUID.fromString("00000000-0000-0000-0000-000000004001"))
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { batchRepository.findByBatchId(batchId) } returns batch(batchId, instructorId)
        every { enrollmentRepository.listActiveStudentIds(batchId) } returns emptyList()
        every { sessionRepository.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs
        val useCase = ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        assertEquals(
            LocalDate.of(2026, 11, 2),
            useCase.execute(batchId, LocalDate.of(2026, 11, 2), LocalTime.of(9, 0), LocalTime.of(11, 0), null).sessionDate,
        )
        assertEquals(
            LocalDate.of(2026, 12, 11),
            useCase.execute(batchId, LocalDate.of(2026, 12, 11), LocalTime.of(9, 0), LocalTime.of(11, 0), null).sessionDate,
        )
    }

    @Test
    fun rejectsSchedulingOutsideBatchRange() {
        val batchId = BatchId(UUID.fromString("00000000-0000-0000-0000-000000004001"))
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { batchRepository.findByBatchId(batchId) } returns batch(batchId, instructorId)
        val useCase = ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        assertThrows<SessionOutsideBatchRangeException> {
            useCase.execute(batchId, LocalDate.of(2026, 11, 1), LocalTime.of(9, 0), LocalTime.of(11, 0), null)
        }
        assertThrows<SessionOutsideBatchRangeException> {
            useCase.execute(batchId, LocalDate.of(2026, 12, 12), LocalTime.of(9, 0), LocalTime.of(11, 0), null)
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsSchedulingWhenEndIsNotAfterStart() {
        val batchId = BatchId(UUID.fromString("00000000-0000-0000-0000-000000004001"))
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { batchRepository.findByBatchId(batchId) } returns batch(batchId, instructorId)
        val useCase = ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        assertThrows<InvalidSessionIntervalException> {
            useCase.execute(batchId, LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(9, 0), null)
        }
        assertThrows<InvalidSessionIntervalException> {
            useCase.execute(batchId, LocalDate.of(2026, 11, 3), LocalTime.of(11, 0), LocalTime.of(9, 0), null)
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun reschedulesSessionAndPublishesRescheduledEvent() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000004101")
        val session = session()
        val newDate = LocalDate.of(2026, 11, 10)
        val envelope = slot<EventEnvelope<*>>()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns batch(session.batchId, instructorId)
        every { enrollmentRepository.listActiveStudentIds(session.batchId) } returns listOf(studentId)
        every { sessionRepository.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated =
            RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher).execute(
                session.batchId,
                session.id,
                newDate,
                LocalTime.of(13, 0),
                LocalTime.of(15, 0),
            )

        assertEquals(newDate, updated.sessionDate)
        assertEquals(LocalTime.of(13, 0), updated.startTime)
        assertEquals("class.session.rescheduled", envelope.captured.eventType)
        val payload = envelope.captured.payload as SessionRescheduledPayload
        assertEquals(session.id.value, payload.sessionId)
        assertEquals(session.batchId.value, payload.batchId)
        assertEquals(session.sessionDate, payload.oldDate)
        assertEquals(newDate, payload.newDate)
        assertEquals(session.startTime, payload.oldStartTime)
        assertEquals(LocalTime.of(13, 0), payload.newStartTime)
        assertEquals(session.endTime, payload.oldEndTime)
        assertEquals(LocalTime.of(15, 0), payload.newEndTime)
        assertEquals(listOf(studentId, instructorId), payload.recipientIds)
    }

    @Test
    fun throwsWhenReschedulingMissingSession() {
        val batchId = BatchId(UUID.randomUUID())
        val sessionId = SessionId(UUID.randomUUID())
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(batchId, sessionId) } returns null

        assertThrows<SessionNotFoundException> {
            RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher).execute(
                batchId,
                sessionId,
                LocalDate.of(2026, 11, 10),
                LocalTime.of(13, 0),
                LocalTime.of(15, 0),
            )
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenReschedulingSessionFromAnotherBatch() {
        val session = session()
        val otherBatchId = BatchId(UUID.randomUUID())
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(otherBatchId, session.id) } returns null

        assertThrows<SessionNotFoundException> {
            RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher).execute(
                otherBatchId,
                session.id,
                LocalDate.of(2026, 11, 10),
                LocalTime.of(13, 0),
                LocalTime.of(15, 0),
            )
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun cancelsSessionAndPublishesCancelledEvent() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val withdrawnOnly = emptyList<UUID>()
        val session = session()
        val envelope = slot<EventEnvelope<*>>()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns batch(session.batchId, instructorId)
        every { enrollmentRepository.listActiveStudentIds(session.batchId) } returns withdrawnOnly
        every { sessionRepository.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
            .execute(session.batchId, session.id)

        assertEquals("class.session.cancelled", envelope.captured.eventType)
        val payload = envelope.captured.payload as SessionCancelledPayload
        assertEquals(session.id.value, payload.sessionId)
        assertEquals(session.batchId.value, payload.batchId)
        assertEquals(session.sessionDate, payload.sessionDate)
        assertEquals(session.startTime, payload.startTime)
        assertEquals(session.endTime, payload.endTime)
        assertEquals(listOf(instructorId), payload.recipientIds)
        verify(exactly = 1) { sessionRepository.save(match { it.status == SessionStatus.CANCELLED }) }
    }

    @Test
    fun doesNotPublishWhenTheBatchForASessionIsGone() {
        val session = session()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns null

        assertThrows<BatchNotFoundException> {
            CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
                .execute(session.batchId, session.id)
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenCancellingSessionFromAnotherBatch() {
        val session = session()
        val otherBatchId = BatchId(UUID.randomUUID())
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(otherBatchId, session.id) } returns null

        assertThrows<SessionNotFoundException> {
            CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
                .execute(otherBatchId, session.id)
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenCancellingMissingSession() {
        val batchId = BatchId(UUID.randomUUID())
        val sessionId = SessionId(UUID.randomUUID())
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(batchId, sessionId) } returns null

        assertThrows<SessionNotFoundException> {
            CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
                .execute(batchId, sessionId)
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun reschedulesSessionOnEitherBatchBoundaryDate() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000004101")
        val session = session()
        val envelope = slot<EventEnvelope<*>>()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns batch(session.batchId, instructorId)
        every { enrollmentRepository.listActiveStudentIds(session.batchId) } returns listOf(studentId)
        every { sessionRepository.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs
        val useCase = RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        val movedToStart =
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 11, 2), LocalTime.of(13, 0), LocalTime.of(15, 0))
        assertEquals(LocalDate.of(2026, 11, 2), movedToStart.sessionDate)
        assertEquals(LocalDate.of(2026, 11, 2), (envelope.captured.payload as SessionRescheduledPayload).newDate)

        val movedToEnd =
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 12, 11), LocalTime.of(13, 0), LocalTime.of(15, 0))
        assertEquals(LocalDate.of(2026, 12, 11), movedToEnd.sessionDate)
        assertEquals(LocalDate.of(2026, 12, 11), (envelope.captured.payload as SessionRescheduledPayload).newDate)
        verify(exactly = 2) { publisher.publish(any()) }
    }

    @Test
    fun rejectsReschedulingOutsideBatchRange() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val session = session()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns batch(session.batchId, instructorId)
        val useCase = RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        assertThrows<SessionOutsideBatchRangeException> {
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 11, 1), LocalTime.of(13, 0), LocalTime.of(15, 0))
        }
        assertThrows<SessionOutsideBatchRangeException> {
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 12, 12), LocalTime.of(13, 0), LocalTime.of(15, 0))
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsReschedulingWhenEndIsNotAfterStart() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val session = session()
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
        every { batchRepository.findByBatchId(session.batchId) } returns batch(session.batchId, instructorId)
        val useCase = RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)

        assertThrows<InvalidSessionIntervalException> {
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(13, 0))
        }
        assertThrows<InvalidSessionIntervalException> {
            useCase.execute(session.batchId, session.id, LocalDate.of(2026, 11, 10), LocalTime.of(15, 0), LocalTime.of(13, 0))
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsReschedulingHeldOrCancelledSession() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val useCase = RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
        every { batchRepository.findByBatchId(any()) } returns batch(BatchId(UUID.randomUUID()), instructorId)

        listOf(SessionStatus.HELD, SessionStatus.CANCELLED).forEach { status ->
            val session = session().copy(status = status)
            every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
            assertThrows<SessionNotPlannedException> {
                useCase.execute(session.batchId, session.id, LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
            }
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsCancellingHeldOrCancelledSession() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000004102")
        val batchRepository = mockk<ClassBatchRepository>()
        val sessionRepository = mockk<ClassSessionRepository>()
        val enrollmentRepository = mockk<EnrollmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val useCase = CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, publisher)
        every { batchRepository.findByBatchId(any()) } returns batch(BatchId(UUID.randomUUID()), instructorId)

        listOf(SessionStatus.HELD, SessionStatus.CANCELLED).forEach { status ->
            val session = session().copy(status = status)
            every { sessionRepository.findByBatchIdAndSessionIdForUpdate(session.batchId, session.id) } returns session
            assertThrows<SessionNotPlannedException> { useCase.execute(session.batchId, session.id) }
        }
        verify(exactly = 0) { sessionRepository.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun listsSessionsForABatch() {
        val batchId = BatchId(UUID.randomUUID())
        val expected = listOf(session(batchId))
        val repo = mockk<ClassSessionRepository>()
        every { repo.listByBatch(batchId) } returns expected

        assertEquals(expected, ListSessionsForBatchUseCase(repo).execute(batchId))
    }

    private fun batch(
        id: BatchId,
        instructorId: UUID = UUID.randomUUID(),
    ) = ClassBatch(
        id = id,
        courseId = CourseId(UUID.randomUUID()),
        instructorId = instructorId,
        startDate = LocalDate.of(2026, 11, 2),
        endDate = LocalDate.of(2026, 12, 11),
    )

    private fun session(batchId: BatchId = BatchId(UUID.randomUUID())) =
        ClassSession(
            id = SessionId(UUID.fromString("00000000-0000-0000-0000-000000004010")),
            batchId = batchId,
            sessionDate = LocalDate.of(2026, 11, 3),
            startTime = LocalTime.of(9, 0),
            endTime = LocalTime.of(11, 0),
            location = "Room 1",
        )
}
