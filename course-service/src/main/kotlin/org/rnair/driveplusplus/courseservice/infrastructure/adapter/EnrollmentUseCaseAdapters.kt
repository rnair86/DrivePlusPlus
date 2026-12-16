package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudent
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollment
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import java.util.UUID

@ApplicationScoped
class EnrollStudentAdapter(
    courseRepository: CourseRepository,
    batchRepository: ClassBatchRepository,
    enrollmentRepository: EnrollmentRepository,
    eventPublisher: DomainEventPublisher,
) : EnrollStudent {
    private val delegate = EnrollStudentUseCase(courseRepository, batchRepository, enrollmentRepository, eventPublisher)

    @Transactional
    override fun execute(
        studentId: UUID,
        batchId: BatchId,
    ): Enrollment = delegate.execute(studentId, batchId)
}

@ApplicationScoped
class WithdrawEnrollmentAdapter(
    enrollmentRepository: EnrollmentRepository,
    eventPublisher: DomainEventPublisher,
) : WithdrawEnrollment {
    private val delegate = WithdrawEnrollmentUseCase(enrollmentRepository, eventPublisher)

    @Transactional
    override fun execute(enrollmentId: EnrollmentId) = delegate.execute(enrollmentId)
}
