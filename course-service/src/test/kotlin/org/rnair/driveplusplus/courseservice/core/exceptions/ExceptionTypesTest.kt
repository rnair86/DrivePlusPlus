package org.rnair.driveplusplus.courseservice.core.exceptions

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class ExceptionTypesTest {
    @Test
    fun everyExceptionCarriesItsProblemType() {
        val id = UUID.fromString("00000000-0000-0000-0000-000000007301")
        val date = LocalDate.of(2026, 11, 2)
        val time = LocalTime.of(9, 0)

        val expected =
            mapOf(
                CourseNotFoundException(CourseId(id)) to "urn:dpp:course-not-found",
                InactiveCourseException(CourseId(id)) to "urn:dpp:inactive-course",
                BatchNotFoundException(BatchId(id)) to "urn:dpp:batch-not-found",
                BatchAtCapacityException(BatchId(id)) to "urn:dpp:batch-full",
                BatchNotScheduledException(BatchId(id), BatchStatus.CANCELLED) to "urn:dpp:batch-not-scheduled",
                AlreadyEnrolledException(id, BatchId(id)) to "urn:dpp:already-enrolled",
                EnrollmentNotFoundException(EnrollmentId(id)) to "urn:dpp:enrollment-not-found",
                SessionNotFoundException(SessionId(id)) to "urn:dpp:session-not-found",
                SessionOutsideBatchRangeException(date, date, date) to "urn:dpp:session-outside-batch",
                InvalidSessionIntervalException(time, time) to "urn:dpp:invalid-session-interval",
                SessionNotPlannedException(SessionId(id), SessionStatus.CANCELLED) to "urn:dpp:session-not-planned",
            )

        expected.forEach { (exception, type) -> assertEquals(type, exception.errorType) }
    }
}
