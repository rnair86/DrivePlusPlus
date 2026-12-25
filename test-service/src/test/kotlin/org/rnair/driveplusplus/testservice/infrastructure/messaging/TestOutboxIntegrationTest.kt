package org.rnair.driveplusplus.testservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import io.quarkus.arc.Arc
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.testservice.application.usecase.CancelTest
import org.rnair.driveplusplus.testservice.application.usecase.FindDueReminderTests
import org.rnair.driveplusplus.testservice.application.usecase.RecordTestResult
import org.rnair.driveplusplus.testservice.application.usecase.RescheduleTest
import org.rnair.driveplusplus.testservice.application.usecase.ScheduleTest
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCancelledException
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCompletedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestInstructorNotAssignedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestPendingResultException
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.infrastructure.awaitBlockedBy
import org.rnair.driveplusplus.testservice.infrastructure.raceFirstCommitWins
import org.rnair.driveplusplus.testservice.infrastructure.scheduling.TestReminderJob
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = TestOutboxInfrastructure::class, restrictToAnnotatedClass = true)
class TestOutboxIntegrationTest {
    @Inject lateinit var entityManager: EntityManager

    @Inject lateinit var schedule: ScheduleTest

    @Inject lateinit var reschedule: RescheduleTest

    @Inject lateinit var cancel: CancelTest

    @Inject lateinit var recordResult: RecordTestResult

    @Inject lateinit var reminders: FindDueReminderTests

    @Inject lateinit var reminderJob: TestReminderJob

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var eligibility: OutboxEligibility

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun aCommittedScheduleStoresTheEventAndARolledBackScheduleStoresNone() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d101")
        val otherStudentId = UUID.fromString("00000000-0000-0000-0000-00000000d102")

        val testId = scheduled(studentId, upcomingStart())

        assertEquals(listOf("test.scheduled"), types(testId))
        assertNull(publishedAtEvent(eventId(testId, "test.scheduled")))

        forcedRollback { schedule.execute(otherStudentId, TestType.MOCK_THEORY, upcomingStart(), "Room 2", null) }
        assertEquals(0L, count("SELECT count(*) FROM test_schedules WHERE student_id = ?1", otherStudentId))
        assertEquals(0L, count("SELECT count(*) FROM outbox_events WHERE payload->>'studentId' = ?1", otherStudentId.toString()))
    }

    @Test
    fun rescheduleCancelResultAndReminderRollBackWithTheirEvents() {
        val start = upcomingStart()
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d111"), start)
        val moved = start.plus(Duration.ofHours(2))

        forcedRollback { reschedule.execute(TestScheduleId(testId), moved) }
        forcedRollback { cancel.execute(TestScheduleId(testId)) }
        forcedRollback { recordResult.execute(TestScheduleId(testId), TestResult.PASS, "Clean run", null) }
        forcedRollback { reminders.execute() }

        assertEquals("SCHEDULED", statusOf(testId))
        assertEquals(start, scheduledAt(testId))
        assertEquals("", reminderAt(testId))
        assertEquals(listOf("test.scheduled"), types(testId))
    }

    @Test
    fun aResultRacingACancellationIsRejectedAndOnlyTheCancellationIsQueued() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d121"), upcomingStart())

        val failure =
            raceFirstCommitWins(
                first = { cancel.execute(TestScheduleId(testId)) },
                second = { recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, null) },
            )

        assertInstanceOf(TestAlreadyCancelledException::class.java, failure)
        assertEquals("CANCELLED", statusOf(testId))
        assertEquals(listOf("test.scheduled", "test.cancelled"), types(testId))
    }

    @Test
    fun twoCompetingResultsKeepOnlyTheFirstResultAndItsEvent() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d211"), upcomingStart())

        val failure =
            raceFirstCommitWins(
                first = { recordResult.execute(TestScheduleId(testId), TestResult.PASS, "first", null) },
                second = { recordResult.execute(TestScheduleId(testId), TestResult.FAIL, "second", null) },
            )

        assertInstanceOf(TestAlreadyCompletedException::class.java, failure)
        assertEquals("COMPLETED", statusOf(testId))
        assertEquals("PASS", resultOf(testId))
        assertEquals(listOf("test.scheduled", "test.result.published"), types(testId))
    }

    @Test
    fun aResultCommittingFirstRejectsACompetingCancellation() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d212"), upcomingStart())

        val failure =
            raceFirstCommitWins(
                first = { recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, null) },
                second = { cancel.execute(TestScheduleId(testId)) },
            )

        assertInstanceOf(TestAlreadyCompletedException::class.java, failure)
        assertEquals("COMPLETED", statusOf(testId))
        assertEquals(listOf("test.scheduled", "test.result.published"), types(testId))
    }

    @Test
    fun aResultCommittingFirstRejectsARescheduleAndKeepsItsReminderBookkeeping() {
        val start = upcomingStart()
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d213"), start)
        reminders.execute()
        val reminderSentAt = reminderAt(testId)
        val reminderEvent = eventId(testId, "test.reminder.due")

        val failure =
            raceFirstCommitWins(
                first = { recordResult.execute(TestScheduleId(testId), TestResult.FAIL, null, null) },
                second = { reschedule.execute(TestScheduleId(testId), start.plus(Duration.ofHours(2))) },
            )

        assertInstanceOf(TestAlreadyCompletedException::class.java, failure)
        assertEquals("COMPLETED", statusOf(testId))
        assertEquals(start, scheduledAt(testId))
        assertEquals(reminderSentAt, reminderAt(testId))
        assertEquals(
            reminderEvent.toString(),
            query("SELECT COALESCE(reminder_event_id::text, '') FROM test_schedules WHERE id = ?1", testId).single(),
        )
        assertEquals(listOf("test.scheduled", "test.reminder.due", "test.result.published"), types(testId))
    }

    @Test
    fun aRescheduleCommittingFirstThenAcceptsAResultForTheMovedTest() {
        val start = upcomingStart()
        val moved = start.plus(Duration.ofHours(2))
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d214"), start)
        reminders.execute()

        val failure =
            raceFirstCommitWins(
                first = { reschedule.execute(TestScheduleId(testId), moved) },
                second = { recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, null) },
            )

        assertNull(failure)
        assertEquals("COMPLETED", statusOf(testId))
        assertEquals(moved, scheduledAt(testId))
        assertEquals("", reminderAt(testId))
        assertEquals("", query("SELECT COALESCE(reminder_event_id::text, '') FROM test_schedules WHERE id = ?1", testId).single())
        assertEquals(listOf("test.scheduled", "test.reminder.due", "test.rescheduled", "test.result.published"), types(testId))
    }

    @Test
    fun competingReschedulesLeaveTheSecondAcceptedStartWithNoReminderBookkeeping() {
        val start = upcomingStart()
        val firstMove = start.plus(Duration.ofHours(2))
        val secondMove = start.plus(Duration.ofHours(5))
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d215"), start)
        reminders.execute()

        val failure =
            raceFirstCommitWins(
                first = { reschedule.execute(TestScheduleId(testId), firstMove) },
                second = { reschedule.execute(TestScheduleId(testId), secondMove) },
            )

        assertNull(failure)
        assertEquals("RESCHEDULED", statusOf(testId))
        assertEquals(secondMove, scheduledAt(testId))
        assertEquals("", reminderAt(testId))
        assertEquals("", query("SELECT COALESCE(reminder_event_id::text, '') FROM test_schedules WHERE id = ?1", testId).single())
        assertEquals(listOf("test.scheduled", "test.reminder.due", "test.rescheduled", "test.rescheduled"), types(testId))
        val secondMovePayload =
            query(
                "SELECT payload::text FROM outbox_events WHERE payload->>'testId' = ?1 AND event_type = 'test.rescheduled' ORDER BY id",
                testId.toString(),
            ).map { mapper.readTree(it) }[1]
        assertEquals(firstMove, payloadInstant(secondMovePayload.get("oldTime")))
        assertEquals(secondMove, payloadInstant(secondMovePayload.get("newTime")))
        assertTrue(secondMovePayload.get("supersededReminderEventId").isNull)
    }

    @Test
    fun onlyTheAssignedInstructorRecordsAResultAgainstTheStoredRow() {
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000d216")
        val testId =
            scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d217"), upcomingStart(), examinerId)

        val denied =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, UUID.randomUUID())
                }
            }.exceptionOrNull()
        assertInstanceOf(TestInstructorNotAssignedException::class.java, rootCause(denied!!))
        assertEquals("SCHEDULED", statusOf(testId))
        assertEquals(listOf("test.scheduled"), types(testId))

        committed {
            recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, examinerId)
        }
        assertEquals("COMPLETED", statusOf(testId))
        assertEquals(listOf("test.scheduled", "test.result.published"), types(testId))
    }

    @Test
    fun aPendingResultLeavesTheTestOpenForItsReminderAndAFinalResult() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d311"), upcomingStart())
        reminders.execute()
        val reminderSentAt = reminderAt(testId)
        val reminderEventId =
            query("SELECT COALESCE(reminder_event_id::text, '') FROM test_schedules WHERE id = ?1", testId).single()

        val denied =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    recordResult.execute(TestScheduleId(testId), TestResult.PENDING, null, null)
                }
            }.exceptionOrNull()
        assertInstanceOf(TestPendingResultException::class.java, rootCause(denied!!))
        assertEquals("SCHEDULED", statusOf(testId))
        assertEquals("", resultOf(testId))
        assertEquals(reminderSentAt, reminderAt(testId))
        assertEquals(
            reminderEventId,
            query("SELECT COALESCE(reminder_event_id::text, '') FROM test_schedules WHERE id = ?1", testId).single(),
        )
        assertEquals(listOf("test.scheduled", "test.reminder.due"), types(testId))

        committed { recordResult.execute(TestScheduleId(testId), TestResult.PASS, null, null) }

        assertEquals("COMPLETED", statusOf(testId))
        assertEquals("PASS", resultOf(testId))
        assertEquals(listOf("test.scheduled", "test.reminder.due", "test.result.published"), types(testId))
    }

    @Test
    fun overlappingReminderRunsQueueOneReminder() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d131"), upcomingStart())

        holdFirstRun { reminderJob.run() }

        assertEquals(1, types(testId).count { it == "test.reminder.due" })
        assertTrue(reminderAt(testId).isNotEmpty())
    }

    @Test
    fun aRescheduledTestIsRemindedForItsNewStartAndAPastTestIsNot() {
        val start = upcomingStart()
        val movedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d141"), start)
        val pastId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d142"), Instant.now().minus(Duration.ofMinutes(30)))
        reminders.execute()
        val moved = start.plus(Duration.ofHours(2))
        committed { reschedule.execute(TestScheduleId(movedId), moved) }

        reminders.execute()

        val queued = reminderStarts(movedId)
        assertEquals(listOf(start, moved), queued)
        assertEquals("", reminderAt(pastId))
        assertEquals(listOf("test.scheduled"), types(pastId))
    }

    @Test
    fun remindersForMovedCancelledAndCompletedTestsAreSuppressed() {
        val start = upcomingStart()
        val movedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d151"), start)
        val cancelledId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d152"), start)
        val completedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d153"), start)
        reminders.execute()
        committed { reschedule.execute(TestScheduleId(movedId), start.plus(Duration.ofHours(3))) }
        committed { cancel.execute(TestScheduleId(cancelledId)) }
        committed { recordResult.execute(TestScheduleId(completedId), TestResult.FAIL, null, null) }

        drainAll()

        listOf(movedId, cancelledId, completedId).forEach { id ->
            val reminder = eventId(id, "test.reminder.due")
            assertNull(publishedAtEvent(reminder))
            assertNotNull(stamp(reminder, "suppressed_at"))
        }
    }

    @Test
    fun aCancelledTestReopenedAtTheSameStartIsRemindedAgain() {
        val start = upcomingStart()
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d1a1"), start)
        reminderJob.run()
        committed { cancel.execute(TestScheduleId(testId)) }
        drainAll()
        committed { reschedule.execute(TestScheduleId(testId), start) }

        reminderJob.run()
        drainAll()

        assertEquals(listOf("suppressed", "published"), reminderOutcomes(testId))
    }

    @Test
    fun aReminderWhoseTestStartsWhileTheRelayWaitsForTheRowIsSuppressed() {
        reminders.execute()
        drainAll()
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d1b1"), upcomingStart())
        reminders.execute()
        val reminder = eventId(testId, "test.reminder.due")
        // Eligibility reads PostgreSQL's clock, so the start and every timing check use it too.
        moveStart(testId, reminder, databaseNow().plus(Duration.ofSeconds(8)).truncatedTo(ChronoUnit.MICROS))
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        var holderPid = 0
        try {
            val holder =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        entityManager
                            .createNativeQuery("SELECT id FROM test_schedules WHERE id = ?1 FOR UPDATE")
                            .setParameter(1, testId)
                            .resultList
                        holderPid = backendPid()
                        locked.countDown()
                        check(release.await(20, TimeUnit.SECONDS)) { "holder was never released" }
                    }
                }
            assertTrue(locked.await(20, TimeUnit.SECONDS))
            val relayed = executor.submit<Int> { relay().drain() }
            awaitBlockedBy(holderPid)
            assertTrue(startsLater(testId), "the relay must be waiting before the test starts")
            val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
            while (startsLater(testId) && System.nanoTime() < deadline) Thread.sleep(100)
            assertTrue(!startsLater(testId), "the test never started")
            release.countDown()
            holder.get(20, TimeUnit.SECONDS)
            relayed.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }

        assertNull(publishedAtEvent(reminder))
        assertNotNull(stamp(reminder, "suppressed_at"))
    }

    @Test
    fun aReminderForAStartThatHasPassedIsSuppressed() {
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d161"), upcomingStart())
        reminders.execute()
        val reminder = eventId(testId, "test.reminder.due")
        moveStart(testId, reminder, Instant.now().minus(Duration.ofMinutes(1)).truncatedTo(ChronoUnit.SECONDS))

        drainAll()

        assertNull(publishedAtEvent(reminder))
        assertNotNull(stamp(reminder, "suppressed_at"))
    }

    @Test
    fun aTestMovedBackToItsOriginalStartPublishesOnlyTheLatestReminder() {
        val start = upcomingStart()
        val moved = start.plus(Duration.ofHours(2))
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d171"), start)
        reminders.execute()
        committed { reschedule.execute(TestScheduleId(testId), moved) }
        reminders.execute()
        committed { reschedule.execute(TestScheduleId(testId), start) }
        reminders.execute()

        drainAll()

        assertEquals(listOf("suppressed", "suppressed", "published"), reminderOutcomes(testId))
        assertEquals(listOf(start, moved, start), reminderStarts(testId))
    }

    @Test
    fun aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIds() {
        drainAll()
        purgeQueue()
        val start = upcomingStart()
        val changedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d181"), start)
        committed { reschedule.execute(TestScheduleId(changedId), start.plus(Duration.ofHours(2))) }
        committed { cancel.execute(TestScheduleId(changedId)) }
        val gradedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d182"), start)
        committed { recordResult.execute(TestScheduleId(gradedId), TestResult.PASS, "Clean run", null) }
        val remindedId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d183"), start)
        reminders.execute()
        val expected =
            listOf(
                eventId(changedId, "test.scheduled"),
                eventId(changedId, "test.rescheduled"),
                eventId(changedId, "test.cancelled"),
                eventId(gradedId, "test.result.published"),
                eventId(remindedId, "test.reminder.due"),
            )

        val committedPayloads = expected.associateWith { payloadOf(it) }

        duringOutage { assertEquals(0, relay().drain()) }
        expected.forEach { id -> assertNull(publishedAtEvent(id)) }
        assertTrue(attempts(expected.first()) >= 1)

        drainAll()

        val deliveries = takeMessages().associateBy { UUID.fromString(mapper.readTree(it.body).get("eventId").asText()) }
        expected.forEach { id ->
            assertContract(id, deliveries.getValue(id))
            assertEquals(committedPayloads.getValue(id), mapper.readTree(deliveries.getValue(id).body).get("payload"))
        }
    }

    @Test
    fun aFailedReminderIsSuppressedWhenTheTestMovesBeforeRecovery() {
        reminders.execute()
        drainAll()
        purgeQueue()
        val start = upcomingStart()
        val testId = scheduled(UUID.fromString("00000000-0000-0000-0000-00000000d191"), start)
        drainAll()
        purgeQueue()
        reminders.execute()
        val reminder = eventId(testId, "test.reminder.due")

        duringOutage { assertEquals(0, relay().drain()) }
        assertNull(publishedAtEvent(reminder))
        assertEquals(1, attempts(reminder))

        committed { reschedule.execute(TestScheduleId(testId), start.plus(Duration.ofHours(2))) }
        val rescheduled = eventId(testId, "test.rescheduled")
        drainAll()

        assertNull(publishedAtEvent(reminder))
        assertNotNull(stamp(reminder, "suppressed_at"))
        val deliveries = takeMessages().associateBy { UUID.fromString(mapper.readTree(it.body).get("eventId").asText()) }
        assertNull(deliveries[reminder])
        assertContract(rescheduled, deliveries.getValue(rescheduled))
    }

    @Test
    fun theOutboxPublisherIsTheOnlyTestPublisher() {
        val publishers = Arc.container().select(DomainEventPublisher::class.java)
        assertTrue(publishers.isResolvable && !publishers.isAmbiguous)
        assertInstanceOf(OutboxEventPublisher::class.java, publisher)
    }

    private fun scheduled(
        studentId: UUID,
        start: Instant,
        examinerId: UUID? = null,
    ): UUID =
        QuarkusTransaction.requiringNew().call {
            schedule.execute(studentId, TestType.OFFICIAL_ROAD, start, "Test centre", examinerId).id.value
        }

    private fun committed(work: () -> Any) {
        QuarkusTransaction.requiringNew().run { work() }
    }

    private fun forcedRollback(work: () -> Any) {
        val failed =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    work()
                    throw IllegalStateException("roll back")
                }
            }
        assertEquals("roll back", failed.exceptionOrNull()?.message)
    }

    private fun upcomingStart(): Instant = Instant.now().plus(Duration.ofHours(3)).truncatedTo(ChronoUnit.HOURS)

    private fun holdFirstRun(work: () -> Unit) {
        val claimed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val held =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        work()
                        claimed.countDown()
                        check(release.await(20, TimeUnit.SECONDS)) { "holder was never released" }
                    }
                }
            assertTrue(claimed.await(20, TimeUnit.SECONDS))
            executor.submit { work() }.get(10, TimeUnit.SECONDS)
            release.countDown()
            held.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private fun duringOutage(work: () -> Unit) {
        OutboxBrokerProxy.cut()
        var failure: Throwable? = null
        try {
            work()
        } catch (thrown: Throwable) {
            failure = thrown
        } finally {
            try {
                OutboxBrokerProxy.start()
            } catch (restart: Throwable) {
                if (failure == null) failure = restart else failure.addSuppressed(restart)
            }
        }
        if (failure != null) throw failure
    }

    private fun relay() = OutboxRelay(repository, sender, eligibility, mapper, Duration.ofSeconds(5), 20, Duration.ZERO, Duration.ZERO)

    private fun drainAll() {
        val restarted = relay()
        repeat(50) {
            restarted.drain()
            if (query("SELECT count(*)::text FROM outbox_events WHERE published_at IS NULL AND suppressed_at IS NULL").single() ==
                "0"
            ) {
                return
            }
        }
        error("pending outbox rows were not drained")
    }

    private fun reminderOutcomes(testId: UUID): List<String?> =
        query(
            """
            SELECT CASE WHEN published_at IS NOT NULL THEN 'published' WHEN suppressed_at IS NOT NULL THEN 'suppressed' ELSE 'pending' END
            FROM outbox_events WHERE payload->>'testId' = ?1 AND event_type = 'test.reminder.due' ORDER BY id
            """.trimIndent(),
            testId.toString(),
        )

    /** Moves the stored start and the queued reminder's payload together, as if the reminder had been queued for it. */
    private fun moveStart(
        testId: UUID,
        reminder: UUID,
        start: Instant,
    ) {
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery("UPDATE test_schedules SET scheduled_at = ?1 WHERE id = ?2")
                .setParameter(1, start)
                .setParameter(2, testId)
                .executeUpdate()
            entityManager
                .createNativeQuery(
                    "UPDATE outbox_events SET payload = jsonb_set(payload, '{scheduledAt}', to_jsonb(CAST(?1 AS text))) WHERE event_id = ?2",
                ).setParameter(1, start.toString())
                .setParameter(2, reminder)
                .executeUpdate()
        }
    }

    private fun databaseNow(): Instant =
        Instant.parse(query("SELECT to_char(clock_timestamp() AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"')").single())

    private fun startsLater(testId: UUID): Boolean =
        query("SELECT (scheduled_at > clock_timestamp())::text FROM test_schedules WHERE id = ?1", testId).single() == "true"

    /** Must run inside the caller's transaction, so it names the connection that holds that transaction's locks. */
    private fun backendPid(): Int = (entityManager.createNativeQuery("SELECT pg_backend_pid()").singleResult as Number).toInt()

    /** Returns the root cause of [second]'s failure, or null when [second] succeeded after [first] committed. */
    private fun raceFirstCommitWins(
        first: () -> Any?,
        second: () -> Any?,
    ): Throwable? = raceFirstCommitWins(first, second, { backendPid() }, { awaitBlockedBy(it) }).exceptionOrNull()

    private fun awaitBlockedBy(holderPid: Int) {
        awaitBlockedBy {
            query("SELECT count(*)::text FROM pg_stat_activity WHERE ?1 = ANY(pg_blocking_pids(pid))", holderPid).single()!!.toInt()
        }
    }

    private fun payloadInstant(node: com.fasterxml.jackson.databind.JsonNode): Instant =
        if (node.isTextual) Instant.parse(node.asText()) else Instant.ofEpochSecond(node.asLong())

    private fun payloadOf(eventId: UUID) =
        mapper.readTree(query("SELECT payload::text FROM outbox_events WHERE event_id = ?1", eventId).single())

    private fun rootCause(failure: Throwable): Throwable = generateSequence(failure) { it.cause }.last()

    private fun statusOf(testId: UUID): String = query("SELECT status FROM test_schedules WHERE id = ?1", testId).single()!!

    private fun resultOf(testId: UUID): String =
        query("SELECT COALESCE(result::text, '') FROM test_schedules WHERE id = ?1", testId).single()!!

    private fun scheduledAt(testId: UUID): Instant =
        Instant.ofEpochSecond(
            query("SELECT extract(epoch FROM scheduled_at)::bigint FROM test_schedules WHERE id = ?1", testId).single()!!.toLong(),
        )

    private fun reminderAt(testId: UUID): String =
        query("SELECT COALESCE(reminder_sent_at::text, '') FROM test_schedules WHERE id = ?1", testId).single()!!

    private fun reminderStarts(testId: UUID): List<Instant> =
        query(
            "SELECT payload->>'scheduledAt' FROM outbox_events WHERE payload->>'testId' = ?1 AND event_type = 'test.reminder.due' ORDER BY id",
            testId.toString(),
        ).map { Instant.parse(it) }

    private fun types(testId: UUID): List<String> =
        query("SELECT event_type FROM outbox_events WHERE payload->>'testId' = ?1 ORDER BY id", testId.toString()).map { it!! }

    private fun eventId(
        testId: UUID,
        eventType: String,
    ): UUID =
        UUID.fromString(
            query(
                "SELECT event_id::text FROM outbox_events WHERE payload->>'testId' = ?1 AND event_type = ?2 ORDER BY id",
                testId.toString(),
                eventType,
            ).single(),
        )

    private fun publishedAtEvent(eventId: UUID): String? = stamp(eventId, "published_at")

    private fun stamp(
        eventId: UUID,
        column: String,
    ): String? = query("SELECT $column::text FROM outbox_events WHERE event_id = ?1", eventId).single()

    private fun attempts(eventId: UUID): Int =
        query("SELECT attempts::text FROM outbox_events WHERE event_id = ?1", eventId).single()!!.toInt()

    private fun queue() = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java) + ".tests"

    private fun purgeQueue() {
        channel { it.queuePurge(queue()) }
    }

    private fun takeMessages(): List<Delivery> {
        val found = mutableListOf<Delivery>()
        channel { amqp ->
            var message = amqp.basicGet(queue(), true)
            while (message != null) {
                found += Delivery(message.envelope.routingKey, message.props.deliveryMode, String(message.body))
                message = amqp.basicGet(queue(), true)
            }
        }
        return found
    }

    private fun channel(action: (com.rabbitmq.client.Channel) -> Unit) {
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }

    private fun assertContract(
        eventId: UUID,
        delivery: Delivery,
    ) {
        val root = mapper.readTree(delivery.body)
        assertEquals(2, delivery.deliveryMode)
        assertEquals(root.get("eventType").asText(), delivery.routingKey)
        assertEquals(eventId.toString(), root.get("eventId").asText())
        val stored = query("SELECT payload::text FROM outbox_events WHERE event_id = ?1", eventId).single()
        assertEquals(mapper.readTree(stored), root.get("payload"))
    }

    private data class Delivery(
        val routingKey: String,
        val deliveryMode: Int,
        val body: String,
    )

    private fun count(
        sql: String,
        id: Any,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            (entityManager.createNativeQuery(sql).setParameter(1, id).singleResult as Number).toLong()
        }

    private fun query(
        sql: String,
        vararg params: Any,
    ): List<String?> =
        QuarkusTransaction.requiringNew().call {
            entityManager.clear()
            val native = entityManager.createNativeQuery(sql)
            params.forEachIndexed { index, value -> native.setParameter(index + 1, value) }
            @Suppress("UNCHECKED_CAST")
            (native.resultList as List<Any?>).map { it?.toString() }
        }
}
