package org.rnair.driveplusplus.testservice.infrastructure.repository

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.infrastructure.awaitBlockedBy
import org.rnair.driveplusplus.testservice.infrastructure.raceFirstCommitWins
import java.time.Instant
import java.util.UUID

@QuarkusTest
class PanacheTestScheduleRepositoryTest {
    @Test
    @TestTransaction
    fun recordResultStoresTheResultAndCompletesTheTest() {
        val repo = PanacheTestScheduleRepository()
        val saved = repo.save(schedule(Instant.parse("2026-11-20T15:00:00Z")))

        repo.recordResult(saved.id, TestResult.PASS, "Clean run")
        repo.getEntityManager().clear()

        val stored = repo.findByTestScheduleId(saved.id)
        assertEquals(TestResult.PASS, stored?.result)
        assertEquals("Clean run", stored?.resultNotes)
        assertEquals(TestScheduleStatus.COMPLETED, stored?.status)
    }

    @Test
    @TestTransaction
    fun claimingRemindersTakesUpcomingScheduledAndRescheduledTestsWithoutAReminder() {
        val repo = PanacheTestScheduleRepository()
        val scheduled = repo.save(schedule(Instant.now().plusSeconds(3600)))
        val rescheduled = repo.save(schedule(Instant.now().plusSeconds(3600), TestScheduleStatus.RESCHEDULED))
        val skipped =
            listOf(
                repo.save(schedule(Instant.now().plusSeconds(3600)).copy(reminderSentAt = Instant.parse("2026-10-01T00:00:00Z"))),
                repo.save(schedule(Instant.now().plusSeconds(3600), TestScheduleStatus.CANCELLED)),
                repo.save(schedule(Instant.now().plusSeconds(3600), TestScheduleStatus.COMPLETED)),
                repo.save(schedule(Instant.now().minusSeconds(60))),
                repo.save(schedule(Instant.now().plusSeconds(60 * 60 * 48))),
            )
        val ours = (listOf(scheduled, rescheduled) + skipped).map { it.id }.toSet()

        val claimed = repo.claimDueReminders(24).filter { it.id in ours }

        assertEquals(setOf(scheduled.id, rescheduled.id), claimed.map { it.id }.toSet())
        claimed.forEach { assertNotNull(repo.findByTestScheduleId(it.id)?.reminderSentAt) }
        val eventId = UUID.randomUUID()
        val storedStart = repo.findByTestScheduleId(scheduled.id)!!.scheduledAt
        assertTrue(repo.recordReminderEvent(scheduled.id, eventId, storedStart))
        assertEquals(eventId, repo.findByTestScheduleId(scheduled.id)?.reminderEventId)
        assertEquals(emptyList<TestSchedule>(), repo.claimDueReminders(24).filter { it.id in ours })
    }

    @Test
    @TestTransaction
    fun recordingAReminderEventForAStaleScheduleLeavesTheTestUntouched() {
        val repo = PanacheTestScheduleRepository()
        val reminded =
            repo.save(
                schedule(Instant.now().plusSeconds(3600))
                    .copy(reminderSentAt = Instant.parse("2026-10-01T00:00:00Z")),
            )
        val staleEventId = UUID.randomUUID()
        // The claimed schedule comes back from the database, whose timestamps carry
        // microsecond precision; compare against the stored start, not the in-memory one.
        val storedStart = repo.findByTestScheduleId(reminded.id)!!.scheduledAt

        assertFalse(repo.recordReminderEvent(reminded.id, staleEventId, storedStart.plusSeconds(3600)))
        assertNull(repo.findByTestScheduleId(reminded.id)?.reminderEventId)

        val currentEventId = UUID.randomUUID()
        assertTrue(repo.recordReminderEvent(reminded.id, currentEventId, storedStart))
        assertEquals(currentEventId, repo.findByTestScheduleId(reminded.id)?.reminderEventId)

        val unclaimed = repo.save(schedule(Instant.now().plusSeconds(3600)))
        val unclaimedStart = repo.findByTestScheduleId(unclaimed.id)!!.scheduledAt
        assertFalse(repo.recordReminderEvent(unclaimed.id, UUID.randomUUID(), unclaimedStart))
        assertNull(repo.findByTestScheduleId(unclaimed.id)?.reminderEventId)
    }

    @Test
    @TestTransaction
    fun theLockedReadSeesAChangeMadeEarlierInTheSameTransaction() {
        val repo = PanacheTestScheduleRepository()
        val saved = repo.save(schedule(Instant.now().plusSeconds(3600)))
        repo.lockByTestScheduleId(saved.id)

        repo.updateStatus(saved.id, TestScheduleStatus.CANCELLED)

        assertEquals(TestScheduleStatus.CANCELLED, repo.lockByTestScheduleId(saved.id)?.status)
    }

    @Test
    fun theLockedReadInAnotherTransactionWaitsAndThenSeesTheCommittedStatus() {
        val saved =
            QuarkusTransaction
                .requiringNew()
                .call { PanacheTestScheduleRepository().save(schedule(Instant.now().plusSeconds(3600))) }

        val seen =
            raceFirstCommitWins(
                first = {
                    val repo = PanacheTestScheduleRepository()
                    repo.lockByTestScheduleId(saved.id)
                    repo.updateStatus(saved.id, TestScheduleStatus.CANCELLED)
                },
                second = { PanacheTestScheduleRepository().lockByTestScheduleId(saved.id) },
                backendPid = {
                    val query =
                        PanacheTestScheduleRepository().getEntityManager().createNativeQuery("SELECT pg_backend_pid()")
                    (query.singleResult as Number).toInt()
                },
                awaitBlocked = { awaitBlockedBy(it) },
            )

        assertEquals(TestScheduleStatus.CANCELLED, seen.getOrThrow()?.status)
    }

    /** Must run inside its own transaction, so it names the connection blocked on the holder. */
    private fun awaitBlockedBy(holderPid: Int) {
        awaitBlockedBy {
            QuarkusTransaction.requiringNew().call {
                val query =
                    PanacheTestScheduleRepository()
                        .getEntityManager()
                        .createNativeQuery("SELECT count(*) FROM pg_stat_activity WHERE ?1 = ANY(pg_blocking_pids(pid))")
                        .setParameter(1, holderPid)
                (query.singleResult as Number).toInt()
            }
        }
    }

    @Test
    @TestTransaction
    fun completedTestsWithPendingResultsAreReportedWithoutModification() {
        val repo = PanacheTestScheduleRepository()
        val pendingCompleted =
            repo.save(schedule(Instant.parse("2026-11-20T15:00:00Z"), TestScheduleStatus.COMPLETED).copy(result = TestResult.PENDING))
        val others =
            listOf(
                repo.save(schedule(Instant.parse("2026-11-21T15:00:00Z"), TestScheduleStatus.COMPLETED).copy(result = TestResult.PASS)),
                repo.save(schedule(Instant.parse("2026-11-22T15:00:00Z")).copy(result = TestResult.PENDING)),
                repo.save(schedule(Instant.parse("2026-11-23T15:00:00Z"), TestScheduleStatus.CANCELLED).copy(result = TestResult.PENDING)),
                repo.save(schedule(Instant.parse("2026-11-24T15:00:00Z"), TestScheduleStatus.COMPLETED)),
            )
        val ours = (listOf(pendingCompleted) + others).map { it.id }.toSet()

        val sql =
            checkNotNull(javaClass.classLoader.getResource("db/preflight/completed-pending-results.sql"))
                .readText()
                .lines()
                .filter { !it.trim().startsWith("--") }
                .joinToString("\n")
                .trim()
                .removeSuffix(";")

        @Suppress("UNCHECKED_CAST")
        val rows = repo.getEntityManager().createNativeQuery(sql).resultList as List<Array<*>>
        val reported = rows.map { TestScheduleId(UUID.fromString(it[0].toString())) }.filter { it in ours }

        assertEquals(listOf(pendingCompleted.id), reported)
        assertEquals("PENDING", rows.single<Array<*>> { UUID.fromString(it[0].toString()) == pendingCompleted.id.value }[4].toString())
        // Read compatibility: the stored row still reads back untouched after the report.
        val stored = repo.findByTestScheduleId(pendingCompleted.id)
        assertEquals(TestScheduleStatus.COMPLETED, stored?.status)
        assertEquals(TestResult.PENDING, stored?.result)
    }

    @Test
    @TestTransaction
    fun saveUpdatesAnExistingTest() {
        val repo = PanacheTestScheduleRepository()
        val saved = repo.save(schedule(Instant.parse("2026-11-20T15:00:00Z")))
        val newTime = Instant.parse("2026-11-21T15:00:00Z")

        val updated = repo.save(saved.copy(scheduledAt = newTime, status = TestScheduleStatus.RESCHEDULED))

        assertEquals(newTime, repo.findByTestScheduleId(saved.id)?.scheduledAt)
        assertEquals(TestScheduleStatus.RESCHEDULED, updated.status)
        assertNull(updated.result)
    }

    private fun schedule(
        scheduledAt: Instant,
        status: TestScheduleStatus = TestScheduleStatus.SCHEDULED,
    ) = TestSchedule(
        id = TestScheduleId(UUID.randomUUID()),
        studentId = UUID.randomUUID(),
        testType = TestType.OFFICIAL_THEORY,
        scheduledAt = scheduledAt,
        location = "Test centre",
        examinerOrInstructorId = null,
        status = status,
    )
}
