package org.rnair.driveplusplus.testservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCancelledException
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCompletedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestInstructorNotAssignedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestPendingResultException
import org.rnair.driveplusplus.testservice.core.exceptions.TestScheduleNotFoundException
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.core.repository.TestScheduleRepository
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

data class TestScheduledPayload(
    val testId: UUID,
    val studentId: UUID,
    val testType: String,
    val scheduledAt: Instant,
)

interface ScheduleTest {
    fun execute(
        studentId: UUID,
        testType: TestType,
        scheduledAt: Instant,
        location: String?,
        examinerId: UUID?,
    ): TestSchedule
}

class ScheduleTestUseCase(
    private val testScheduleRepository: TestScheduleRepository,
    private val eventPublisher: DomainEventPublisher,
) : ScheduleTest {
    override fun execute(
        studentId: UUID,
        testType: TestType,
        scheduledAt: Instant,
        location: String?,
        examinerId: UUID?,
    ): TestSchedule {
        val start = storedPrecision(scheduledAt)
        val test =
            testScheduleRepository.save(
                TestSchedule(
                    TestScheduleId(UUID.randomUUID()),
                    studentId,
                    testType,
                    start,
                    location,
                    examinerId,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "test.scheduled",
                source = "test-service",
                payload = TestScheduledPayload(test.id.value, studentId, testType.name, start),
            ),
        )
        return test
    }
}

interface RescheduleTest {
    fun execute(
        id: TestScheduleId,
        newTime: Instant,
    ): TestSchedule
}

class RescheduleTestUseCase(
    private val testScheduleRepository: TestScheduleRepository,
    private val eventPublisher: DomainEventPublisher,
) : RescheduleTest {
    override fun execute(
        id: TestScheduleId,
        newTime: Instant,
    ): TestSchedule {
        val existing = testScheduleRepository.lockByTestScheduleId(id) ?: throw TestScheduleNotFoundException(id)
        if (existing.status == TestScheduleStatus.COMPLETED) throw TestAlreadyCompletedException(id)
        val start = storedPrecision(newTime)
        // A queued reminder stays valid only for an open test at the same start.
        val keepReminder = existing.scheduledAt == start && existing.status != TestScheduleStatus.CANCELLED
        val updated =
            testScheduleRepository.save(
                existing.copy(
                    scheduledAt = start,
                    status = TestScheduleStatus.RESCHEDULED,
                    reminderSentAt = if (keepReminder) existing.reminderSentAt else null,
                    reminderEventId = if (keepReminder) existing.reminderEventId else null,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "test.rescheduled",
                source = "test-service",
                payload =
                    mapOf(
                        "testId" to id.value,
                        "oldTime" to existing.scheduledAt,
                        "newTime" to start,
                        "supersededReminderEventId" to if (keepReminder) null else existing.reminderEventId,
                    ),
            ),
        )
        return updated
    }
}

interface CancelTest {
    fun execute(id: TestScheduleId)
}

class CancelTestUseCase(
    private val testScheduleRepository: TestScheduleRepository,
    private val eventPublisher: DomainEventPublisher,
) : CancelTest {
    override fun execute(id: TestScheduleId) {
        val existing = testScheduleRepository.lockByTestScheduleId(id) ?: throw TestScheduleNotFoundException(id)
        rejectClosed(existing)
        testScheduleRepository.updateStatus(id, TestScheduleStatus.CANCELLED)
        eventPublisher.publish(
            EventEnvelope(
                eventType = "test.cancelled",
                source = "test-service",
                payload = mapOf("testId" to id.value, "studentId" to existing.studentId),
            ),
        )
    }
}

interface RecordTestResult {
    fun execute(
        id: TestScheduleId,
        result: TestResult,
        notes: String?,
        requiredExaminerId: UUID?,
    )
}

class RecordTestResultUseCase(
    private val testScheduleRepository: TestScheduleRepository,
    private val eventPublisher: DomainEventPublisher,
) : RecordTestResult {
    // requiredExaminerId is derived by the REST adapter from the verified JWT: null imposes no assignment
    // constraint (admin), otherwise it is the caller's canonical subject id and must equal the locked row's examiner.
    override fun execute(
        id: TestScheduleId,
        result: TestResult,
        notes: String?,
        requiredExaminerId: UUID?,
    ) {
        // Only final results complete a test; reject before locking so a pending submission changes nothing.
        if (result == TestResult.PENDING) throw TestPendingResultException(id)
        val existing = testScheduleRepository.lockByTestScheduleId(id) ?: throw TestScheduleNotFoundException(id)
        // Re-verify against the locked row: the adapter's read is unlocked and may be stale.
        if (requiredExaminerId != null && existing.examinerOrInstructorId != requiredExaminerId) {
            throw TestInstructorNotAssignedException(id)
        }
        rejectClosed(existing)
        testScheduleRepository.recordResult(id, result, notes)
        eventPublisher.publish(
            EventEnvelope(
                eventType = "test.result.published",
                source = "test-service",
                payload = mapOf("testId" to id.value, "studentId" to existing.studentId, "result" to result.name),
            ),
        )
    }
}

class GetTestScheduleUseCase(
    private val repo: TestScheduleRepository,
) {
    fun execute(id: TestScheduleId): TestSchedule = repo.findByTestScheduleId(id) ?: throw TestScheduleNotFoundException(id)
}

class ListTestsForStudentUseCase(
    private val repo: TestScheduleRepository,
) {
    fun execute(studentId: UUID): List<TestSchedule> = repo.listByStudent(studentId)
}

/** PostgreSQL keeps microseconds, so a start is compared and published at that precision. */
private fun storedPrecision(start: Instant): Instant = start.truncatedTo(ChronoUnit.MICROS)

private fun rejectClosed(test: TestSchedule) {
    when (test.status) {
        TestScheduleStatus.COMPLETED -> throw TestAlreadyCompletedException(test.id)
        TestScheduleStatus.CANCELLED -> throw TestAlreadyCancelledException(test.id)
        TestScheduleStatus.SCHEDULED, TestScheduleStatus.RESCHEDULED -> Unit
    }
}
