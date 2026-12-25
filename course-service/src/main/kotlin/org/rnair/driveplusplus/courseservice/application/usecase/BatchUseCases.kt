package org.rnair.driveplusplus.courseservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.CourseNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InactiveCourseException
import org.rnair.driveplusplus.courseservice.core.exceptions.InvalidBatchException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.repository.ClassBatchRepository
import org.rnair.driveplusplus.courseservice.core.repository.CourseRepository
import org.rnair.driveplusplus.courseservice.core.repository.EnrollmentRepository
import java.time.LocalDate
import java.util.UUID

data class BatchCreatedPayload(
    val batchId: UUID,
    val courseId: UUID,
    val instructorId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
)

interface CreateClassBatch {
    fun execute(
        courseId: CourseId,
        instructorId: UUID,
        startDate: LocalDate,
        endDate: LocalDate,
        capacity: Int,
    ): ClassBatch
}

class CreateClassBatchUseCase(
    private val courseRepository: CourseRepository,
    private val batchRepository: ClassBatchRepository,
    private val eventPublisher: DomainEventPublisher,
) : CreateClassBatch {
    override fun execute(
        courseId: CourseId,
        instructorId: UUID,
        startDate: LocalDate,
        endDate: LocalDate,
        capacity: Int,
    ): ClassBatch {
        if (capacity < 1) throw InvalidBatchException("capacity must be at least 1")
        if (endDate.isBefore(startDate)) throw InvalidBatchException("endDate must not be before startDate")
        // Locked so a concurrent deactivation cannot slip between the check and the insert.
        val course = courseRepository.findByCourseIdForUpdate(courseId) ?: throw CourseNotFoundException(courseId)
        if (!course.active) throw InactiveCourseException(courseId)
        val batch =
            batchRepository.save(
                ClassBatch(
                    BatchId(UUID.randomUUID()),
                    courseId,
                    instructorId,
                    startDate,
                    endDate,
                    capacity,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "class.batch.created",
                source = "course-service",
                payload = BatchCreatedPayload(batch.id.value, courseId.value, instructorId, startDate, endDate),
            ),
        )
        return batch
    }
}

data class BatchSeats(
    val batch: ClassBatch,
    val seatsLeft: Int,
)

fun ClassBatch.seats(activeEnrollments: Int) = BatchSeats(this, (capacity - activeEnrollments).coerceAtLeast(0))

class GetBatchUseCase(
    private val repo: ClassBatchRepository,
    private val enrollmentRepository: EnrollmentRepository,
) {
    fun execute(batchId: BatchId): BatchSeats {
        val batch = repo.findByBatchId(batchId) ?: throw BatchNotFoundException(batchId)
        return batch.seats(enrollmentRepository.countActiveForBatch(batchId).toInt())
    }
}

class ListBatchesUseCase(
    private val repo: ClassBatchRepository,
    private val enrollmentRepository: EnrollmentRepository,
) {
    fun execute(
        courseId: CourseId?,
        instructorId: UUID?,
        status: BatchStatus?,
        page: PageRequest,
    ): PageResult<BatchSeats> {
        val batches = repo.list(courseId, instructorId, status, page)
        val active = enrollmentRepository.countActiveByBatchIds(batches.items.map { it.id })
        val items = batches.items.map { it.seats(active[it.id] ?: 0) }
        return PageResult(items, batches.page, batches.size, batches.totalElements)
    }
}
