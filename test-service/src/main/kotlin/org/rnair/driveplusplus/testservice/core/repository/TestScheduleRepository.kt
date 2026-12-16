package org.rnair.driveplusplus.testservice.core.repository

import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import java.time.Instant
import java.util.UUID

interface TestScheduleRepository {
    fun save(test: TestSchedule): TestSchedule

    fun findByTestScheduleId(id: TestScheduleId): TestSchedule?

    /** Reads the test and holds its row lock until the transaction ends, so a competing change waits and sees this one. */
    fun lockByTestScheduleId(id: TestScheduleId): TestSchedule?

    fun listByStudent(studentId: UUID): List<TestSchedule>

    /**
     * Read-only preflight: completed tests still carrying a pending result from before final-only
     * validation, reported in schedule order for explicit review. Never modifies a row.
     */
    fun findCompletedWithPendingResults(): List<TestSchedule>

    /** Marks the reminders this transaction claimed. A concurrent claim skips locked rows. */
    fun claimDueReminders(withinHours: Long): List<TestSchedule>

    /**
     * Points the test at the reminder event this transaction is about to store, but only
     * while [scheduledStart] is still the current start and the reminder was claimed for it.
     * Returns false when the schedule has moved on, so a stale job publishes nothing.
     */
    fun recordReminderEvent(
        id: TestScheduleId,
        eventId: UUID,
        scheduledStart: Instant,
    ): Boolean

    fun updateStatus(
        id: TestScheduleId,
        status: TestScheduleStatus,
    )

    fun recordResult(
        id: TestScheduleId,
        result: TestResult,
        notes: String?,
    )
}
