package org.rnair.driveplusplus.courseservice.core.exceptions

import com.rnair.drivingplusplus.commons.error.ConflictException
import com.rnair.drivingplusplus.commons.error.NotFoundException
import com.rnair.drivingplusplus.commons.error.ValidationException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class CourseNotFoundException(
    id: CourseId,
) : NotFoundException("Course not found: ${id.value}")

class InactiveCourseException(
    id: CourseId,
) : ConflictException("Course is inactive: ${id.value}")

class BatchNotFoundException(
    id: BatchId,
) : NotFoundException("Batch not found: ${id.value}")

class BatchAtCapacityException(
    id: BatchId,
) : ConflictException("Batch at capacity: ${id.value}")

class BatchNotScheduledException(
    id: BatchId,
    status: BatchStatus,
) : ConflictException("Batch is not scheduled: ${id.value} (${status.name})")

class AlreadyEnrolledException(
    studentId: UUID,
    batchId: BatchId,
) : ConflictException("Student $studentId already enrolled in batch ${batchId.value}")

class EnrollmentNotFoundException(
    id: EnrollmentId,
) : NotFoundException("Enrollment not found: ${id.value}")

class SessionNotFoundException(
    id: SessionId,
) : NotFoundException("Session not found: ${id.value}")

class SessionOutsideBatchRangeException(
    date: LocalDate,
    batchStart: LocalDate,
    batchEnd: LocalDate,
) : ValidationException("Session date $date is outside batch range $batchStart to $batchEnd")

class InvalidSessionIntervalException(
    start: LocalTime,
    end: LocalTime,
) : ValidationException("Session end $end must be after start $start")

class SessionNotPlannedException(
    id: SessionId,
    status: SessionStatus,
) : ConflictException("Session ${id.value} is $status")
