package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InvalidSessionIntervalException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionNotPlannedException
import org.rnair.driveplusplus.courseservice.core.exceptions.SessionOutsideBatchRangeException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class SessionScheduledPayload(
    val sessionId: UUID,
    val batchId: UUID,
    val sessionDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val recipientIds: List<UUID>,
)

interface ScheduleSession {
    fun execute(
        batchId: BatchId,
        date: LocalDate,
        start: LocalTime,
        end: LocalTime,
        location: String?,
    ): ClassSession
}

class ScheduleSessionUseCase(
    private val batchRepository: ClassBatchRepository,
    private val sessionRepository: ClassSessionRepository,
    private val enrollmentRepository: EnrollmentRepository,
    private val eventPublisher: DomainEventPublisher,
) : ScheduleSession {
    override fun execute(
        batchId: BatchId,
        date: LocalDate,
        start: LocalTime,
        end: LocalTime,
        location: String?,
    ): ClassSession {
        val batch = batchRepository.findByBatchId(batchId) ?: throw BatchNotFoundException(batchId)
        validateSessionDate(batch, date)
        validateSessionInterval(start, end)
        val session =
            sessionRepository.save(
                ClassSession(
                    SessionId(UUID.randomUUID()),
                    batchId,
                    date,
                    start,
                    end,
                    location,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "class.session.scheduled",
                source = "course-service",
                payload =
                    SessionScheduledPayload(
                        session.id.value,
                        batchId.value,
                        date,
                        start,
                        end,
                        sessionAudience(batch, enrollmentRepository),
                    ),
            ),
        )
        return session
    }
}

data class SessionRescheduledPayload(
    val sessionId: UUID,
    val batchId: UUID,
    val oldDate: LocalDate,
    val newDate: LocalDate,
    val oldStartTime: LocalTime,
    val newStartTime: LocalTime,
    val oldEndTime: LocalTime,
    val newEndTime: LocalTime,
    val recipientIds: List<UUID>,
)

interface RescheduleSession {
    fun execute(
        batchId: BatchId,
        sessionId: SessionId,
        newDate: LocalDate,
        newStart: LocalTime,
        newEnd: LocalTime,
    ): ClassSession
}

class RescheduleSessionUseCase(
    private val batchRepository: ClassBatchRepository,
    private val sessionRepository: ClassSessionRepository,
    private val enrollmentRepository: EnrollmentRepository,
    private val eventPublisher: DomainEventPublisher,
) : RescheduleSession {
    override fun execute(
        batchId: BatchId,
        sessionId: SessionId,
        newDate: LocalDate,
        newStart: LocalTime,
        newEnd: LocalTime,
    ): ClassSession {
        val existing =
            sessionRepository.findByBatchIdAndSessionIdForUpdate(batchId, sessionId) ?: throw SessionNotFoundException(sessionId)
        val batch = batchRepository.findByBatchId(existing.batchId) ?: throw BatchNotFoundException(existing.batchId)
        validateSessionDate(batch, newDate)
        validateSessionInterval(newStart, newEnd)
        requirePlanned(existing)
        val updated = sessionRepository.save(existing.copy(sessionDate = newDate, startTime = newStart, endTime = newEnd))
        eventPublisher.publish(
            EventEnvelope(
                eventType = "class.session.rescheduled",
                source = "course-service",
                payload =
                    SessionRescheduledPayload(
                        sessionId.value,
                        existing.batchId.value,
                        existing.sessionDate,
                        newDate,
                        existing.startTime,
                        newStart,
                        existing.endTime,
                        newEnd,
                        sessionAudience(batch, enrollmentRepository),
                    ),
            ),
        )
        return updated
    }
}

data class SessionCancelledPayload(
    val sessionId: UUID,
    val batchId: UUID,
    val sessionDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val recipientIds: List<UUID>,
)

interface CancelSession {
    fun execute(
        batchId: BatchId,
        sessionId: SessionId,
    )
}

class CancelSessionUseCase(
    private val batchRepository: ClassBatchRepository,
    private val sessionRepository: ClassSessionRepository,
    private val enrollmentRepository: EnrollmentRepository,
    private val eventPublisher: DomainEventPublisher,
) : CancelSession {
    override fun execute(
        batchId: BatchId,
        sessionId: SessionId,
    ) {
        val existing =
            sessionRepository.findByBatchIdAndSessionIdForUpdate(batchId, sessionId) ?: throw SessionNotFoundException(sessionId)
        val batch = batchRepository.findByBatchId(existing.batchId) ?: throw BatchNotFoundException(existing.batchId)
        requirePlanned(existing)
        sessionRepository.save(existing.copy(status = SessionStatus.CANCELLED))
        eventPublisher.publish(
            EventEnvelope(
                eventType = "class.session.cancelled",
                source = "course-service",
                payload =
                    SessionCancelledPayload(
                        sessionId.value,
                        existing.batchId.value,
                        existing.sessionDate,
                        existing.startTime,
                        existing.endTime,
                        sessionAudience(batch, enrollmentRepository),
                    ),
            ),
        )
    }
}

private fun validateSessionDate(
    batch: ClassBatch,
    date: LocalDate,
) {
    if (date.isBefore(batch.startDate) || date.isAfter(batch.endDate)) {
        throw SessionOutsideBatchRangeException(date, batch.startDate, batch.endDate)
    }
}

private fun validateSessionInterval(
    start: LocalTime,
    end: LocalTime,
) {
    if (!end.isAfter(start)) throw InvalidSessionIntervalException(start, end)
}

private fun requirePlanned(session: ClassSession) {
    if (session.status != SessionStatus.PLANNED) throw SessionNotPlannedException(session.id, session.status)
}

private fun sessionAudience(
    batch: ClassBatch,
    enrollmentRepository: EnrollmentRepository,
): List<UUID> = (enrollmentRepository.listActiveStudentIds(batch.id) + batch.instructorId).distinct()

class ListSessionsForBatchUseCase(
    private val repo: ClassSessionRepository,
) {
    fun execute(batchId: BatchId): List<ClassSession> = repo.listByBatch(batchId)
}
