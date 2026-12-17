package org.rnair.driveplusplus.testservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.testservice.application.usecase.FindDueReminderTests
import org.rnair.driveplusplus.testservice.application.usecase.FindDueReminderTestsUseCase
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository

@ApplicationScoped
class FindDueReminderTestsAdapter(
    testScheduleRepository: TestScheduleRepository,
    eventPublisher: DomainEventPublisher,
) : FindDueReminderTests {
    private val delegate = FindDueReminderTestsUseCase(testScheduleRepository, eventPublisher)

    @Transactional
    override fun execute() = delegate.execute()
}
