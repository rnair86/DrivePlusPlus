package org.rnair.driveplusplus.courseservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.courseservice.application.usecase.CreateClassBatch
import org.rnair.driveplusplus.courseservice.application.usecase.CreateClassBatchUseCase
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import java.time.LocalDate
import java.util.UUID

@ApplicationScoped
class CreateClassBatchAdapter(
    courseRepository: CourseRepository,
    batchRepository: ClassBatchRepository,
    eventPublisher: DomainEventPublisher,
) : CreateClassBatch {
    private val delegate = CreateClassBatchUseCase(courseRepository, batchRepository, eventPublisher)

    @Transactional
    override fun execute(
        courseId: CourseId,
        instructorId: UUID,
        startDate: LocalDate,
        endDate: LocalDate,
        capacity: Int,
    ): ClassBatch = delegate.execute(courseId, instructorId, startDate, endDate, capacity)
}
