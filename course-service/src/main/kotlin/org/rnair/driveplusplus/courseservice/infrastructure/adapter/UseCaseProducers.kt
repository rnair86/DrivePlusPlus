package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.courseservice.application.usecase.GetCourseUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListBatchesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListCoursesUseCase
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun getCourseUseCase(repo: CourseRepository) = GetCourseUseCase(repo)

    @Produces
    fun listCoursesUseCase(repo: CourseRepository) = ListCoursesUseCase(repo)

    @Produces
    fun listBatchesUseCase(repo: ClassBatchRepository) = ListBatchesUseCase(repo)
}
