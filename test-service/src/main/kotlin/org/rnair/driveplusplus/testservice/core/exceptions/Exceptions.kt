package org.rnair.driveplusplus.testservice.core.exceptions

import com.rnair.drivingplusplus.commons.error.ConflictException
import com.rnair.drivingplusplus.commons.error.NotFoundException
import com.rnair.drivingplusplus.commons.error.ValidationException
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId

class TestScheduleNotFoundException(
    id: TestScheduleId,
) : NotFoundException("Test schedule not found: ${id.value}")

class TestAlreadyCompletedException(
    id: TestScheduleId,
) : ConflictException("Test already completed: ${id.value}")

class TestAlreadyCancelledException(
    id: TestScheduleId,
) : ConflictException("Test already cancelled: ${id.value}")

// The REST adapter must convert this to a 403; uncaught it maps to 422 via ValidationException.
class TestInstructorNotAssignedException(
    id: TestScheduleId,
) : ValidationException("Caller is not the assigned examiner for test: ${id.value}")

class TestPendingResultException(
    id: TestScheduleId,
) : ValidationException("Result must be PASS or FAIL for test: ${id.value}")
