package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSession
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSessionUseCase
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import java.time.LocalDate
import java.time.LocalTime

@ApplicationScoped
class ScheduleSessionAdapter(
    batchRepository: ClassBatchRepository,
    sessionRepository: ClassSessionRepository,
    enrollmentRepository: EnrollmentRepository,
    eventPublisher: DomainEventPublisher,
) : ScheduleSession {
    private val delegate = ScheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, eventPublisher)

    @Transactional
    override fun execute(
        batchId: BatchId,
        date: LocalDate,
        start: LocalTime,
        end: LocalTime,
        location: String?,
    ): ClassSession = delegate.execute(batchId, date, start, end, location)
}

@ApplicationScoped
class RescheduleSessionAdapter(
    batchRepository: ClassBatchRepository,
    sessionRepository: ClassSessionRepository,
    enrollmentRepository: EnrollmentRepository,
    eventPublisher: DomainEventPublisher,
) : RescheduleSession {
    private val delegate = RescheduleSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, eventPublisher)

    @Transactional
    override fun execute(
        batchId: BatchId,
        sessionId: SessionId,
        newDate: LocalDate,
        newStart: LocalTime,
        newEnd: LocalTime,
    ): ClassSession = delegate.execute(batchId, sessionId, newDate, newStart, newEnd)
}

@ApplicationScoped
class CancelSessionAdapter(
    batchRepository: ClassBatchRepository,
    sessionRepository: ClassSessionRepository,
    enrollmentRepository: EnrollmentRepository,
    eventPublisher: DomainEventPublisher,
) : CancelSession {
    private val delegate = CancelSessionUseCase(batchRepository, sessionRepository, enrollmentRepository, eventPublisher)

    @Transactional
    override fun execute(
        batchId: BatchId,
        sessionId: SessionId,
    ) = delegate.execute(batchId, sessionId)
}
