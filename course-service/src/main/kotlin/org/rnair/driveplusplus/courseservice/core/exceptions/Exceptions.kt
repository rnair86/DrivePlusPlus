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

class InvalidCourseException(
    reason: String,
) : ValidationException("Invalid course: $reason", "urn:dpp:invalid-course")

class CourseNotFoundException(
    id: CourseId,
) : NotFoundException("Course not found: ${id.value}", "urn:dpp:course-not-found")

class InactiveCourseException(
    id: CourseId,
) : ConflictException("Course is inactive: ${id.value}", "urn:dpp:inactive-course")

class InvalidBatchException(
    reason: String,
) : ValidationException("Invalid batch: $reason", "urn:dpp:invalid-batch")

class BatchNotFoundException(
    id: BatchId,
) : NotFoundException("Batch not found: ${id.value}", "urn:dpp:batch-not-found")

class BatchAtCapacityException(
    id: BatchId,
) : ConflictException("Batch at capacity: ${id.value}", "urn:dpp:batch-full")

class BatchNotScheduledException(
    id: BatchId,
    status: BatchStatus,
) : ConflictException("Batch is not scheduled: ${id.value} (${status.name})", "urn:dpp:batch-not-scheduled")

class AlreadyEnrolledException(
    studentId: UUID,
    batchId: BatchId,
) : ConflictException("Student $studentId already enrolled in batch ${batchId.value}", "urn:dpp:already-enrolled")

class EnrollmentNotFoundException(
    id: EnrollmentId,
) : NotFoundException("Enrollment not found: ${id.value}", "urn:dpp:enrollment-not-found")

class SessionNotFoundException(
    id: SessionId,
) : NotFoundException("Session not found: ${id.value}", "urn:dpp:session-not-found")

class SessionOutsideBatchRangeException(
    date: LocalDate,
    batchStart: LocalDate,
    batchEnd: LocalDate,
) : ValidationException("Session date $date is outside batch range $batchStart to $batchEnd", "urn:dpp:session-outside-batch")

class InvalidSessionIntervalException(
    start: LocalTime,
    end: LocalTime,
) : ValidationException("Session end $end must be after start $start", "urn:dpp:invalid-session-interval")

class SessionNotPlannedException(
    id: SessionId,
    status: SessionStatus,
) : ConflictException("Session ${id.value} is $status", "urn:dpp:session-not-planned")
