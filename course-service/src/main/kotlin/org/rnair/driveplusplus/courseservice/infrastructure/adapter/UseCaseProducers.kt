package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.courseservice.application.usecase.GetBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.GetCourseUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.GetEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListBatchesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListCoursesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListEnrollmentsForStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListSessionsForBatchUseCase
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.ClassSessionRepository
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun getCourseUseCase(repo: CourseRepository) = GetCourseUseCase(repo)

    @Produces
    fun listCoursesUseCase(repo: CourseRepository) = ListCoursesUseCase(repo)

    @Produces
    fun getBatchUseCase(
        repo: ClassBatchRepository,
        enrollmentRepository: EnrollmentRepository,
    ) = GetBatchUseCase(repo, enrollmentRepository)

    @Produces
    fun listBatchesUseCase(
        repo: ClassBatchRepository,
        enrollmentRepository: EnrollmentRepository,
    ) = ListBatchesUseCase(repo, enrollmentRepository)

    @Produces
    fun getEnrollmentUseCase(repo: EnrollmentRepository) = GetEnrollmentUseCase(repo)

    @Produces
    fun listEnrollmentsForStudentUseCase(repo: EnrollmentRepository) = ListEnrollmentsForStudentUseCase(repo)

    @Produces
    fun listSessionsForBatchUseCase(repo: ClassSessionRepository) = ListSessionsForBatchUseCase(repo)
}
