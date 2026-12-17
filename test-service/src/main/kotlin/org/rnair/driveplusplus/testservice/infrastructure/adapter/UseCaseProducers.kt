package org.rnair.driveplusplus.testservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.testservice.application.usecase.GetTestScheduleUseCase
import org.rnair.driveplusplus.testservice.application.usecase.ListTestsForStudentUseCase
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun getTestScheduleUseCase(repo: TestScheduleRepository) = GetTestScheduleUseCase(repo)

    @Produces
    fun listTestsForStudentUseCase(repo: TestScheduleRepository) = ListTestsForStudentUseCase(repo)
}
