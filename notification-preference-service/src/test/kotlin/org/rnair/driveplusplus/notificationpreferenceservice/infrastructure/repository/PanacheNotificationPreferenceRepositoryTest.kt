package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.PreferenceUpdatedPayload
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.SeedDefaultPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@QuarkusTest
class PanacheNotificationPreferenceRepositoryTest {
    @Test
    @TestTransaction
    fun upsertInsertsThenUpdatesTheSameKeyAndDoesNotReturnAnotherUsersRows() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val otherUserId = UUID.randomUUID()
        repo.upsert(preference(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))
        repo.upsert(preference(otherUserId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))

        val updated =
            repo.upsert(
                preference(
                    userId,
                    NotificationEventType.APPOINTMENT_CREATED,
                    NotificationChannel.EMAIL,
                    enabled = false,
                    quietHoursStart = LocalTime.of(22, 0),
                    quietHoursEnd = LocalTime.of(7, 0),
                ),
            )

        assertEquals(false, updated.enabled)
        assertEquals(LocalTime.of(22, 0), updated.quietHoursStart)
        assertEquals(LocalTime.of(7, 0), updated.quietHoursEnd)
        val rows = repo.findAllForUser(userId)
        assertEquals(1, rows.size)
        assertEquals(updated, rows.single())
        assertNull(repo.findOne(userId, NotificationEventType.TEST_SCHEDULED, NotificationChannel.EMAIL))
        assertEquals(1, repo.findAllForUser(otherUserId).size)
    }

    @Test
    @TestTransaction
    fun everyExplicitWriteAdvancesTheRevisionByOne() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val type = NotificationEventType.PAYMENT_DUE
        val channel = NotificationChannel.EMAIL

        val first =
            repo.upsert(
                preference(userId, type, channel, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
            )
        val second = repo.setEnabled(userId, type, channel, false)
        val third = repo.upsert(preference(userId, type, channel, enabled = true))

        assertEquals(listOf(1L, 2L, 3L), listOf(first.revision, second.revision, third.revision))
        assertEquals(false, second.enabled)
        assertEquals(LocalTime.of(22, 0), second.quietHoursStart)
        assertEquals(LocalTime.of(7, 0), second.quietHoursEnd)
        assertNull(third.quietHoursStart)
        assertEquals(third, repo.findOne(userId, type, channel))
    }

    // Database compatibility only: code that predates the column still inserts and updates (the column defaults
    // to 1) but never advances it. Runtime compatibility is not provided; see local/preference-revision-rollout.md.
    @Test
    @TestTransaction
    fun theColumnDefaultKeepsPreRevisionStatementsWorkingButTheyDoNotAdvanceTheRevision() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val em = repo.getEntityManager()
        em
            .createNativeQuery(
                "INSERT INTO notification_preferences (user_id, event_type, channel, enabled) VALUES (?1, 'PAYMENT_DUE', 'EMAIL', true)",
            ).setParameter(1, userId)
            .executeUpdate()
        em
            .createNativeQuery("UPDATE notification_preferences SET enabled = false WHERE user_id = ?1")
            .setParameter(1, userId)
            .executeUpdate()
        repo.getSession().clear()

        val row = repo.findOne(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL)!!

        assertEquals(false, row.enabled)
        assertEquals(1L, row.revision)
    }

    @Test
    @TestTransaction
    fun setEnabledOnAMissingRowInsertsRevisionOneWithNoQuietHours() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()

        val stored = repo.setEnabled(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.SMS, false)

        assertEquals(
            NotificationPreference(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.SMS, false, null, null, 1),
            stored,
        )
    }

    @Test
    fun concurrentWritesToOneKeyGetDistinctIncreasingRevisionsAndEachEventMatchesItsStoredState() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val type = NotificationEventType.PAYMENT_DUE
        val channel = NotificationChannel.EMAIL
        val writers = 16
        val events = ConcurrentLinkedQueue<PreferenceUpdatedPayload>()
        val publisher =
            object : DomainEventPublisher {
                override fun publish(envelope: EventEnvelope<*>) {
                    events += envelope.payload as PreferenceUpdatedPayload
                }
            }
        val toggle = TogglePreferenceUseCase(repo, publisher)
        val upsert = UpsertPreferencesUseCase(repo, publisher)
        val pool = Executors.newFixedThreadPool(writers)
        val start = CountDownLatch(1)
        try {
            val futures =
                (0 until writers).map { i ->
                    pool.submit {
                        start.await()
                        // Alternate the two write paths and the stored value so a mixed-up event is detectable.
                        QuarkusTransaction.requiringNew().run {
                            if (i % 2 == 0) {
                                toggle.execute(userId, type, channel, i % 4 == 0)
                            } else {
                                upsert.execute(userId, listOf(preference(userId, type, channel, enabled = i % 4 == 1)))
                            }
                        }
                    }
                }
            start.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }

            val payloads = events.toList()
            assertEquals(writers, payloads.size)
            assertEquals((1L..writers).toList(), payloads.map { it.revision }.sorted())
            val finalRow = QuarkusTransaction.requiringNew().call { repo.findOne(userId, type, channel) }!!
            assertEquals(writers.toLong(), finalRow.revision)
            val last = payloads.single { it.revision == finalRow.revision }
            assertEquals(finalRow.enabled, last.enabled)
        } finally {
            pool.shutdownNow()
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    @Test
    @TestTransaction
    fun insertIfAbsentInsertsOnceAndLeavesAnExistingOptOutInPlace() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val saved =
            preference(
                userId,
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(23, 0),
                quietHoursEnd = LocalTime.of(5, 30),
            )

        assertTrue(
            repo.insertIfAbsent(
                preference(userId, NotificationEventType.PAYMENT_OVERDUE, NotificationChannel.EMAIL),
            ),
        )
        repo.upsert(saved)
        repo.getSession().flush()

        assertFalse(
            repo.insertIfAbsent(
                preference(
                    userId,
                    NotificationEventType.TEST_REMINDER,
                    NotificationChannel.EMAIL,
                    enabled = true,
                ),
            ),
        )
        repo.getSession().clear()

        assertEquals(
            preference(userId, NotificationEventType.PAYMENT_OVERDUE, NotificationChannel.EMAIL).copy(revision = 1),
            repo.findOne(userId, NotificationEventType.PAYMENT_OVERDUE, NotificationChannel.EMAIL),
        )
        assertEquals(saved.copy(revision = 1), repo.findOne(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL))
        assertEquals(2, repo.findAllForUser(userId).size)
    }

    @Test
    @TestTransaction
    fun insertIfAbsentStoresFractionalQuietHours() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val start = LocalTime.of(22, 0, 0, 123_456_000)
        val end = LocalTime.of(7, 30, 15, 654_321_000)

        assertTrue(
            repo.insertIfAbsent(
                preference(
                    userId,
                    NotificationEventType.APPOINTMENT_REMINDER,
                    NotificationChannel.EMAIL,
                    enabled = false,
                    quietHoursStart = start,
                    quietHoursEnd = end,
                ),
            ),
        )
        repo.getSession().clear()

        val stored =
            repo
                .getEntityManager()
                .createNativeQuery(
                    """
                    SELECT to_char(quiet_hours_start, 'HH24:MI:SS.US')
                        || '|' || to_char(quiet_hours_end, 'HH24:MI:SS.US')
                    FROM notification_preferences
                    WHERE user_id = ?1 AND event_type = ?2 AND channel = ?3
                    """.trimIndent(),
                ).setParameter(1, userId)
                .setParameter(2, NotificationEventType.APPOINTMENT_REMINDER.name)
                .setParameter(3, NotificationChannel.EMAIL.name)
                .singleResult as String
        val (storedStart, storedEnd) = stored.split("|")

        assertEquals(start, LocalTime.parse(storedStart))
        assertEquals(end, LocalTime.parse(storedEnd))
    }

    @Test
    fun concurrentSeedBlocksOnAnOpenExplicitPreferenceAndDoesNotOverwriteIt() {
        val repo = PanacheNotificationPreferenceRepository()
        val seed = SeedDefaultPreferencesUseCase(repo)
        val userId = UUID.randomUUID()
        val explicitName = "dpp7-explicit-$userId"
        val seedName = "dpp7-seed-$userId"
        val saved =
            preference(
                userId,
                NotificationEventType.APPOINTMENT_CREATED,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )
        val rowVisible = CountDownLatch(1)
        val releaseExplicit = CountDownLatch(1)
        val explicitFailure = AtomicReference<Throwable>()
        val seedFailure = AtomicReference<Throwable>()

        val explicitThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, explicitName)
                        repo.upsert(saved)
                        repo.getSession().flush()
                        rowVisible.countDown()
                        if (!releaseExplicit.await(15, TimeUnit.SECONDS)) {
                            throw IllegalStateException("timed out waiting to commit the explicit preference")
                        }
                    }
                } catch (failure: Throwable) {
                    explicitFailure.set(failure)
                } finally {
                    rowVisible.countDown()
                }
            }, "explicit-preference")

        val seedThread =
            Thread({
                try {
                    if (!rowVisible.await(10, TimeUnit.SECONDS)) {
                        throw IllegalStateException("timed out waiting for the explicit preference insert")
                    }
                    explicitFailure.get()?.let { throw it }
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, seedName)
                        seed.execute(userId, "STUDENT")
                    }
                } catch (failure: Throwable) {
                    seedFailure.set(failure)
                }
            }, "seed-defaults")

        try {
            explicitThread.start()
            seedThread.start()
            assertTrue(
                waitUntilSeedBlockedByExplicit(repo, seedName, explicitName, seedThread, explicitFailure, seedFailure),
                "seed backend did not block on the open explicit transaction",
            )
            releaseExplicit.countDown()
            explicitThread.join(15_000)
            seedThread.join(15_000)

            explicitFailure.get()?.let { throw it }
            seedFailure.get()?.let { throw it }
            assertFalse(explicitThread.isAlive)
            assertFalse(seedThread.isAlive)

            val rows =
                QuarkusTransaction.requiringNew().call {
                    repo.findAllForUser(userId)
                }
            assertEquals(7, rows.size)
            assertEquals(7, rows.map { it.eventType }.toSet().size)
            assertEquals(
                setOf(
                    NotificationEventType.APPOINTMENT_CREATED,
                    NotificationEventType.APPOINTMENT_REMINDER,
                    NotificationEventType.TEST_SCHEDULED,
                    NotificationEventType.TEST_REMINDER,
                    NotificationEventType.TEST_RESULT_PUBLISHED,
                    NotificationEventType.PAYMENT_DUE,
                    NotificationEventType.PAYMENT_OVERDUE,
                ),
                rows.map { it.eventType }.toSet(),
            )
            assertEquals(saved.copy(revision = 1), rows.single { it.eventType == NotificationEventType.APPOINTMENT_CREATED })
            assertTrue(rows.all { it.channel == NotificationChannel.EMAIL })
            assertTrue(
                rows
                    .filter { it.eventType != NotificationEventType.APPOINTMENT_CREATED }
                    .all { it.enabled && it.quietHoursStart == null && it.quietHoursEnd == null },
            )
        } finally {
            releaseExplicit.countDown()
            if (explicitThread.state != Thread.State.NEW) {
                explicitThread.join(15_000)
            }
            if (seedThread.state != Thread.State.NEW) {
                seedThread.join(15_000)
            }
            QuarkusTransaction.requiringNew().run {
                repo.delete("userId", userId)
            }
        }
    }

    @Test
    fun theLaterCommittedExplicitWriteWinsAndBothFirstWritesSucceed() {
        val repo = PanacheNotificationPreferenceRepository()
        val userId = UUID.randomUUID()
        val type = NotificationEventType.PAYMENT_DUE
        val channel = NotificationChannel.EMAIL
        val firstName = "dpp27-first-$userId"
        val secondName = "dpp27-second-$userId"
        val visible = CountDownLatch(1)
        val release = CountDownLatch(1)
        val firstFailure = AtomicReference<Throwable>()
        val secondFailure = AtomicReference<Throwable>()
        val secondSaved = AtomicReference<NotificationPreference>()

        val firstThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, firstName)
                        repo.upsert(
                            preference(
                                userId,
                                type,
                                channel,
                                enabled = false,
                                quietHoursStart = LocalTime.of(21, 0),
                                quietHoursEnd = LocalTime.of(6, 0),
                            ),
                        )
                        repo.getSession().flush()
                        visible.countDown()
                        if (!release.await(15, TimeUnit.SECONDS)) {
                            throw IllegalStateException("timed out waiting to commit the first preference")
                        }
                    }
                } catch (error: Throwable) {
                    firstFailure.set(error)
                } finally {
                    visible.countDown()
                }
            }, "first-preference")
        val secondThread =
            Thread({
                try {
                    if (!visible.await(10, TimeUnit.SECONDS)) {
                        throw IllegalStateException("timed out waiting for the first preference insert")
                    }
                    firstFailure.get()?.let { throw it }
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, secondName)
                        secondSaved.set(repo.upsert(preference(userId, type, channel, enabled = true)))
                    }
                } catch (error: Throwable) {
                    secondFailure.set(error)
                }
            }, "second-preference")

        try {
            firstThread.start()
            secondThread.start()
            assertTrue(
                waitUntilOneBlocksTheOther(repo, secondName, firstName, secondThread, firstThread, secondFailure, firstFailure),
                "second write did not block on the open first write",
            )
            release.countDown()
            firstThread.join(15_000)
            secondThread.join(15_000)
            firstFailure.get()?.let { throw it }
            secondFailure.get()?.let { throw it }

            val stored = secondSaved.get()
            assertEquals(true, stored.enabled)
            assertNull(stored.quietHoursStart)
            assertNull(stored.quietHoursEnd)
            assertEquals(2L, stored.revision)
            val row = QuarkusTransaction.requiringNew().call { repo.findOne(userId, type, channel) }
            assertEquals(stored, row)
        } finally {
            release.countDown()
            if (firstThread.state != Thread.State.NEW) firstThread.join(15_000)
            if (secondThread.state != Thread.State.NEW) secondThread.join(15_000)
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    @Test
    fun aToggleThatCommitsAfterAQuietHoursEditKeepsThoseHours() {
        val repo = PanacheNotificationPreferenceRepository()
        val toggle = TogglePreferenceUseCase(repo, IgnoringPublisher)
        val userId = UUID.randomUUID()
        val type = NotificationEventType.APPOINTMENT_REMINDER
        val channel = NotificationChannel.EMAIL
        val editName = "dpp27-hours-$userId"
        val toggleName = "dpp27-toggle-$userId"
        val visible = CountDownLatch(1)
        val release = CountDownLatch(1)
        val editFailure = AtomicReference<Throwable>()
        val toggleFailure = AtomicReference<Throwable>()
        val toggled = AtomicReference<NotificationPreference>()

        val editThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, editName)
                        repo.upsert(
                            preference(
                                userId,
                                type,
                                channel,
                                enabled = true,
                                quietHoursStart = LocalTime.of(22, 0),
                                quietHoursEnd = LocalTime.of(7, 0),
                            ),
                        )
                        repo.getSession().flush()
                        visible.countDown()
                        if (!release.await(15, TimeUnit.SECONDS)) {
                            throw IllegalStateException("timed out waiting to commit quiet hours")
                        }
                    }
                } catch (error: Throwable) {
                    editFailure.set(error)
                } finally {
                    visible.countDown()
                }
            }, "quiet-hours")
        val toggleThread =
            Thread({
                try {
                    if (!visible.await(10, TimeUnit.SECONDS)) {
                        throw IllegalStateException("timed out waiting for the quiet-hours edit")
                    }
                    editFailure.get()?.let { throw it }
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, toggleName)
                        toggled.set(toggle.execute(userId, type, channel, false))
                    }
                } catch (error: Throwable) {
                    toggleFailure.set(error)
                }
            }, "toggle-preference")

        try {
            editThread.start()
            toggleThread.start()
            assertTrue(
                waitUntilOneBlocksTheOther(repo, toggleName, editName, toggleThread, editThread, toggleFailure, editFailure),
                "toggle did not block on the open quiet-hours edit",
            )
            release.countDown()
            editThread.join(15_000)
            toggleThread.join(15_000)
            editFailure.get()?.let { throw it }
            toggleFailure.get()?.let { throw it }

            val stored = toggled.get()
            assertEquals(false, stored.enabled)
            assertEquals(LocalTime.of(22, 0), stored.quietHoursStart)
            assertEquals(LocalTime.of(7, 0), stored.quietHoursEnd)
            assertEquals(2L, stored.revision)
            val row = QuarkusTransaction.requiringNew().call { repo.findOne(userId, type, channel) }
            assertEquals(stored, row)
        } finally {
            release.countDown()
            if (editThread.state != Thread.State.NEW) editThread.join(15_000)
            if (toggleThread.state != Thread.State.NEW) toggleThread.join(15_000)
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    @Test
    fun oppositeBulkBatchesBothCommit() {
        val repo = PanacheNotificationPreferenceRepository()
        val gate = FirstWriteOverlap(repo)
        val upsert = UpsertPreferencesUseCase(gate, IgnoringPublisher)
        val userId = UUID.randomUUID()
        val appointment =
            preference(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, enabled = true)
        val reminder =
            preference(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, enabled = false)
        val nameA = "dpp27-bulk-a-$userId"
        val nameB = "dpp27-bulk-b-$userId"
        val release = CountDownLatch(1)
        val finished = AtomicInteger()
        val failureA = AtomicReference<Throwable>()
        val failureB = AtomicReference<Throwable>()

        fun runBatch(
            name: String,
            preferences: List<NotificationPreference>,
            failure: AtomicReference<Throwable>,
        ) {
            try {
                QuarkusTransaction.requiringNew().run {
                    setLocalApplicationName(repo, name)
                    upsert.execute(userId, preferences)
                    if (finished.incrementAndGet() == 1) {
                        if (!release.await(15, TimeUnit.SECONDS)) {
                            throw IllegalStateException("timed out holding the first bulk edit")
                        }
                    }
                }
            } catch (error: Throwable) {
                failure.set(error)
            }
        }

        val threadA = Thread({ runBatch(nameA, listOf(reminder, appointment), failureA) }, "bulk-a")
        val threadB = Thread({ runBatch(nameB, listOf(appointment, reminder), failureB) }, "bulk-b")
        try {
            threadA.start()
            threadB.start()
            assertTrue(
                waitUntilOneBlocksTheOther(repo, nameA, nameB, threadA, threadB, failureA, failureB),
                "bulk edits did not overlap",
            )
            release.countDown()
            threadA.join(15_000)
            threadB.join(15_000)
            failureA.get()?.let { throw it }
            failureB.get()?.let { throw it }
            assertFalse(threadA.isAlive)
            assertFalse(threadB.isAlive)
            val rows = QuarkusTransaction.requiringNew().call { repo.findAllForUser(userId) }
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.revision == 2L })
        } finally {
            release.countDown()
            if (threadA.state != Thread.State.NEW) threadA.join(15_000)
            if (threadB.state != Thread.State.NEW) threadB.join(15_000)
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    @Test
    fun explicitBulkFirstWriteAndStudentSeedBothSucceed() {
        val repo = PanacheNotificationPreferenceRepository()
        val gate = SeedOverlapGate(repo)
        val upsert = UpsertPreferencesUseCase(gate, IgnoringPublisher)
        val seed = SeedDefaultPreferencesUseCase(gate)
        val userId = UUID.randomUUID()
        val paymentDue =
            preference(
                userId,
                NotificationEventType.PAYMENT_DUE,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )
        val testScheduled =
            preference(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(21, 0),
                quietHoursEnd = LocalTime.of(6, 0),
            )
        val explicitName = "dpp27-explicit-$userId"
        val seedName = "dpp27-seed-$userId"
        val txRelease = CountDownLatch(1)
        val finished = AtomicInteger()
        val explicitFailure = AtomicReference<Throwable>()
        val seedFailure = AtomicReference<Throwable>()

        fun holdFirstToFinish() {
            if (finished.incrementAndGet() == 1 && !txRelease.await(15, TimeUnit.SECONDS)) {
                throw IllegalStateException("timed out holding the first preference transaction")
            }
        }

        val explicitThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, explicitName)
                        upsert.execute(userId, listOf(testScheduled, paymentDue))
                        holdFirstToFinish()
                    }
                } catch (error: Throwable) {
                    explicitFailure.set(error)
                }
            }, "explicit-bulk")
        val seedThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        setLocalApplicationName(repo, seedName)
                        seed.execute(userId, "STUDENT")
                        holdFirstToFinish()
                    }
                } catch (error: Throwable) {
                    seedFailure.set(error)
                }
            }, "student-seed")

        try {
            explicitThread.start()
            seedThread.start()
            steerSeedOverlap(repo, gate, explicitName, seedName, explicitThread, seedThread, explicitFailure, seedFailure)
            gate.releaseExplicit()
            gate.releaseSeed()
            txRelease.countDown()
            explicitThread.join(15_000)
            seedThread.join(15_000)
            explicitFailure.get()?.let { throw it }
            seedFailure.get()?.let { throw it }
            assertFalse(explicitThread.isAlive)
            assertFalse(seedThread.isAlive)

            val rows = QuarkusTransaction.requiringNew().call { repo.findAllForUser(userId) }
            assertEquals(7, rows.size)
            val due = rows.single { it.eventType == NotificationEventType.PAYMENT_DUE }
            val scheduled = rows.single { it.eventType == NotificationEventType.TEST_SCHEDULED }
            assertEquals(false, due.enabled)
            assertEquals(LocalTime.of(22, 0), due.quietHoursStart)
            assertEquals(LocalTime.of(7, 0), due.quietHoursEnd)
            assertEquals(false, scheduled.enabled)
            assertEquals(LocalTime.of(21, 0), scheduled.quietHoursStart)
            assertEquals(LocalTime.of(6, 0), scheduled.quietHoursEnd)
            assertTrue(
                rows
                    .filter {
                        it.eventType != NotificationEventType.PAYMENT_DUE && it.eventType != NotificationEventType.TEST_SCHEDULED
                    }.all { it.enabled && it.quietHoursStart == null && it.quietHoursEnd == null },
            )
        } finally {
            gate.releaseExplicit()
            gate.releaseSeed()
            txRelease.countDown()
            if (explicitThread.state != Thread.State.NEW) explicitThread.join(15_000)
            if (seedThread.state != Thread.State.NEW) seedThread.join(15_000)
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    private fun steerSeedOverlap(
        repo: PanacheNotificationPreferenceRepository,
        gate: SeedOverlapGate,
        explicitName: String,
        seedName: String,
        explicitThread: Thread,
        seedThread: Thread,
        explicitFailure: AtomicReference<Throwable>,
        seedFailure: AtomicReference<Throwable>,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var releasedExplicit = false
        var releasedSeed = false
        while (System.nanoTime() < deadline) {
            explicitFailure.get()?.let { throw it }
            seedFailure.get()?.let { throw it }
            val explicitHasPaymentDue = gate.explicitLockedPaymentDue.count == 0L
            val seedHasTestScheduled = gate.seedLockedTestScheduled.count == 0L
            if (explicitHasPaymentDue && seedHasTestScheduled) {
                gate.releaseExplicit()
                gate.releaseSeed()
                return
            }
            if (!releasedExplicit && explicitHasPaymentDue &&
                seedBlockedByExplicit(repo, seedName, explicitName)
            ) {
                gate.releaseExplicit()
                releasedExplicit = true
            }
            if (!releasedSeed && seedHasTestScheduled &&
                seedBlockedByExplicit(repo, explicitName, seedName)
            ) {
                releasedSeed = true
            }
            if (releasedExplicit || releasedSeed) {
                gate.releaseExplicit()
                gate.releaseSeed()
                return
            }
            if (!explicitThread.isAlive || !seedThread.isAlive) {
                explicitFailure.get()?.let { throw it }
                seedFailure.get()?.let { throw it }
                throw IllegalStateException("a preference write finished before the seed and explicit batch overlapped")
            }
            Thread.yield()
        }
        throw IllegalStateException("seed and explicit batch did not overlap")
    }

    private fun setLocalApplicationName(
        repo: PanacheNotificationPreferenceRepository,
        name: String,
    ) {
        repo.getSession().doWork { connection: java.sql.Connection ->
            connection.prepareStatement("SELECT set_config('application_name', ?, true)").use { statement ->
                statement.setString(1, name)
                statement.execute()
            }
        }
    }

    private fun waitUntilSeedBlockedByExplicit(
        repo: PanacheNotificationPreferenceRepository,
        seedName: String,
        explicitName: String,
        seedThread: Thread,
        explicitFailure: AtomicReference<Throwable>,
        seedFailure: AtomicReference<Throwable>,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            explicitFailure.get()?.let { throw it }
            seedFailure.get()?.let { throw it }
            if (seedBlockedByExplicit(repo, seedName, explicitName)) {
                return true
            }
            if (!seedThread.isAlive) {
                seedFailure.get()?.let { throw it }
                throw IllegalStateException("seed thread finished before it blocked on the explicit transaction")
            }
            Thread.yield()
        }
        return false
    }

    private fun waitUntilOneBlocksTheOther(
        repo: PanacheNotificationPreferenceRepository,
        firstName: String,
        secondName: String,
        firstThread: Thread,
        secondThread: Thread,
        firstFailure: AtomicReference<Throwable>,
        secondFailure: AtomicReference<Throwable>,
    ): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            firstFailure.get()?.let { throw it }
            secondFailure.get()?.let { throw it }
            if (seedBlockedByExplicit(repo, firstName, secondName) || seedBlockedByExplicit(repo, secondName, firstName)) {
                return true
            }
            if (!firstThread.isAlive || !secondThread.isAlive) {
                firstFailure.get()?.let { throw it }
                secondFailure.get()?.let { throw it }
                throw IllegalStateException("a preference write finished before the two transactions overlapped")
            }
            Thread.yield()
        }
        return false
    }

    private fun seedBlockedByExplicit(
        repo: PanacheNotificationPreferenceRepository,
        seedName: String,
        explicitName: String,
    ): Boolean =
        QuarkusTransaction.requiringNew().call {
            repo.getSession().doReturningWork { connection: java.sql.Connection ->
                connection.prepareStatement(seedBlockedByExplicitSql).use { statement ->
                    statement.setString(1, seedName)
                    statement.setString(2, explicitName)
                    statement.executeQuery().use { results -> results.next() }
                }
            }
        }

    private fun preference(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean = true,
        quietHoursStart: LocalTime? = null,
        quietHoursEnd: LocalTime? = null,
    ) = NotificationPreference(userId, eventType, channel, enabled, quietHoursStart, quietHoursEnd)
}

private class FirstWriteOverlap(
    private val delegate: PanacheNotificationPreferenceRepository,
) : NotificationPreferenceRepository by delegate {
    private val entered = AtomicInteger()
    private val callsByThread = java.util.concurrent.ConcurrentHashMap<Long, AtomicInteger>()

    override fun upsert(preference: NotificationPreference): NotificationPreference {
        val mine = callsByThread.computeIfAbsent(Thread.currentThread().threadId()) { AtomicInteger() }
        val call = mine.incrementAndGet()
        val seen = entered.incrementAndGet()
        val stored = delegate.upsert(preference)
        delegate.getSession().flush()
        if (call == 1 && seen == 1) {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (entered.get() < 2) {
                if (System.nanoTime() > deadline) {
                    throw IllegalStateException("second bulk edit did not enter upsert")
                }
                Thread.yield()
            }
        }
        return stored
    }
}

private class SeedOverlapGate(
    private val delegate: PanacheNotificationPreferenceRepository,
) : NotificationPreferenceRepository by delegate {
    val explicitLockedPaymentDue = CountDownLatch(1)
    val seedLockedTestScheduled = CountDownLatch(1)
    private val releaseExplicitLatch = CountDownLatch(1)
    private val releaseSeedLatch = CountDownLatch(1)

    fun releaseExplicit() = releaseExplicitLatch.countDown()

    fun releaseSeed() = releaseSeedLatch.countDown()

    override fun upsert(preference: NotificationPreference): NotificationPreference {
        val stored = delegate.upsert(preference)
        delegate.getSession().flush()
        if (preference.eventType == NotificationEventType.PAYMENT_DUE) {
            explicitLockedPaymentDue.countDown()
            if (!releaseExplicitLatch.await(15, TimeUnit.SECONDS)) {
                throw IllegalStateException("timed out holding PAYMENT_DUE")
            }
        }
        return stored
    }

    override fun insertIfAbsent(preference: NotificationPreference): Boolean {
        val inserted = delegate.insertIfAbsent(preference)
        delegate.getSession().flush()
        if (preference.eventType == NotificationEventType.TEST_SCHEDULED) {
            seedLockedTestScheduled.countDown()
            // Wait only while the explicit batch has not yet been released past PAYMENT_DUE.
            // Once that batch has moved on, this row is no longer the other side of the crossing.
            if (releaseExplicitLatch.count > 0L && !releaseSeedLatch.await(15, TimeUnit.SECONDS)) {
                throw IllegalStateException("timed out holding TEST_SCHEDULED")
            }
        }
        return inserted
    }
}

private object IgnoringPublisher : DomainEventPublisher {
    override fun publish(envelope: EventEnvelope<*>) = Unit
}

private val seedBlockedByExplicitSql =
    """
    SELECT 1
    FROM pg_stat_activity seed
    JOIN pg_locks waiting
      ON waiting.pid = seed.pid
     AND NOT waiting.granted
    JOIN pg_locks held
      ON held.granted
     AND held.pid <> waiting.pid
     AND held.locktype = waiting.locktype
     AND held.database IS NOT DISTINCT FROM waiting.database
     AND held.relation IS NOT DISTINCT FROM waiting.relation
     AND held.page IS NOT DISTINCT FROM waiting.page
     AND held.tuple IS NOT DISTINCT FROM waiting.tuple
     AND held.virtualxid IS NOT DISTINCT FROM waiting.virtualxid
     AND held.transactionid IS NOT DISTINCT FROM waiting.transactionid
     AND held.classid IS NOT DISTINCT FROM waiting.classid
     AND held.objid IS NOT DISTINCT FROM waiting.objid
     AND held.objsubid IS NOT DISTINCT FROM waiting.objsubid
    JOIN pg_stat_activity holder ON holder.pid = held.pid
    WHERE seed.application_name = ?
      AND holder.application_name = ?
    """.trimIndent()
