package org.rnair.driveplusplus.testservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.testservice.application.usecase.CancelTest
import org.rnair.driveplusplus.testservice.application.usecase.CancelTestUseCase
import org.rnair.driveplusplus.testservice.application.usecase.RecordTestResult
import org.rnair.driveplusplus.testservice.application.usecase.RecordTestResultUseCase
import org.rnair.driveplusplus.testservice.application.usecase.RescheduleTest
import org.rnair.driveplusplus.testservice.application.usecase.RescheduleTestUseCase
import org.rnair.driveplusplus.testservice.application.usecase.ScheduleTest
import org.rnair.driveplusplus.testservice.application.usecase.ScheduleTestUseCase
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository
import java.time.Instant
import java.util.UUID

@ApplicationScoped
class ScheduleTestAdapter(
    testScheduleRepository: TestScheduleRepository,
    eventPublisher: DomainEventPublisher,
) : ScheduleTest {
    private val delegate = ScheduleTestUseCase(testScheduleRepository, eventPublisher)

    @Transactional
    override fun execute(
        studentId: UUID,
        testType: TestType,
        scheduledAt: Instant,
        location: String?,
        examinerId: UUID?,
    ): TestSchedule = delegate.execute(studentId, testType, scheduledAt, location, examinerId)
}

@ApplicationScoped
class RescheduleTestAdapter(
    testScheduleRepository: TestScheduleRepository,
    eventPublisher: DomainEventPublisher,
) : RescheduleTest {
    private val delegate = RescheduleTestUseCase(testScheduleRepository, eventPublisher)

    @Transactional
    override fun execute(
        id: TestScheduleId,
        newTime: Instant,
    ): TestSchedule = delegate.execute(id, newTime)
}

@ApplicationScoped
class CancelTestAdapter(
    testScheduleRepository: TestScheduleRepository,
    eventPublisher: DomainEventPublisher,
) : CancelTest {
    private val delegate = CancelTestUseCase(testScheduleRepository, eventPublisher)

    @Transactional
    override fun execute(id: TestScheduleId) = delegate.execute(id)
}

@ApplicationScoped
class RecordTestResultAdapter(
    testScheduleRepository: TestScheduleRepository,
    eventPublisher: DomainEventPublisher,
) : RecordTestResult {
    private val delegate = RecordTestResultUseCase(testScheduleRepository, eventPublisher)

    @Transactional
    override fun execute(
        id: TestScheduleId,
        result: TestResult,
        notes: String?,
        requiredExaminerId: UUID?,
    ) = delegate.execute(id, result, notes, requiredExaminerId)
}
