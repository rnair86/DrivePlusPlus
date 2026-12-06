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
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
