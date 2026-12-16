package org.rnair.driveplusplus.notificationpreferenceservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

class PreferenceUseCasesTest {
    @Test
    fun upsertPublishesOneEventPerRowAndLeavesOtherRowsInPlace() {
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000c001")
        val repo = InMemoryPreferenceRepository()
        val kept =
            preference(
                userId,
                NotificationEventType.PAYMENT_RECEIVED,
                NotificationChannel.SMS,
            )
        val storedKept = repo.upsert(kept)
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        val requested =
            listOf(
                preference(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL),
                preference(UUID.randomUUID(), NotificationEventType.TEST_REMINDER, NotificationChannel.PUSH, enabled = false),
            )

        val saved = UpsertPreferencesUseCase(repo, publisher).execute(userId, requested)

        assertEquals(userId, saved[0].userId)
        assertEquals(userId, saved[1].userId)
        assertEquals(2, published.size)
        assertTrue(published.all { it.eventType == "preference.updated" && it.source == "notification-preference-service" })
        val payloads = published.map { it.payload as PreferenceUpdatedPayload }
        assertEquals("APPOINTMENT_CREATED", payloads[0].eventType)
        assertEquals("EMAIL", payloads[0].channel)
        assertEquals(true, payloads[0].enabled)
        assertEquals("TEST_REMINDER", payloads[1].eventType)
        assertEquals(false, payloads[1].enabled)
        assertEquals(3, repo.findAllForUser(userId).size)
        assertEquals(storedKept, repo.findOne(userId, NotificationEventType.PAYMENT_RECEIVED, NotificationChannel.SMS))
    }

    @Test
    fun secondUpsertUpdatesEnabledAndQuietHours() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        every { publisher.publish(any()) } just runs
        val useCase = UpsertPreferencesUseCase(repo, publisher)
        useCase.execute(userId, listOf(preference(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL)))

        val updated =
            useCase.execute(
                userId,
                listOf(
                    preference(
                        userId,
                        NotificationEventType.PAYMENT_DUE,
                        NotificationChannel.EMAIL,
                        enabled = false,
                        quietHoursStart = LocalTime.of(22, 0),
                        quietHoursEnd = LocalTime.of(7, 0),
                    ),
                ),
            )

        assertEquals(1, repo.findAllForUser(userId).size)
        assertEquals(false, updated.single().enabled)
        assertEquals(LocalTime.of(22, 0), updated.single().quietHoursStart)
        assertEquals(LocalTime.of(7, 0), updated.single().quietHoursEnd)
    }

    @Test
    fun publishedPayloadsCarryTheSavedQuietHoursIncludingAnExplicitClear() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        val upsert = UpsertPreferencesUseCase(repo, publisher)
        val type = NotificationEventType.APPOINTMENT_REMINDER
        val channel = NotificationChannel.EMAIL

        upsert.execute(
            userId,
            listOf(
                preference(
                    userId,
                    type,
                    channel,
                    quietHoursStart = LocalTime.of(22, 0),
                    quietHoursEnd = LocalTime.of(7, 0),
                ),
            ),
        )
        TogglePreferenceUseCase(repo, publisher).execute(userId, type, channel, false)
        upsert.execute(userId, listOf(preference(userId, type, channel, enabled = true)))
        PublishPreferenceSnapshotUseCase(repo, publisher).execute()

        val payloads = published.map { it.payload as PreferenceUpdatedPayload }
        assertEquals(listOf(LocalTime.of(22, 0), LocalTime.of(22, 0), null, null), payloads.map { it.quietHoursStart })
        assertEquals(listOf(LocalTime.of(7, 0), LocalTime.of(7, 0), null, null), payloads.map { it.quietHoursEnd })
    }

    @Test
    fun toggleKeepsQuietHoursOnAnExistingRow() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        repo.upsert(
            preference(
                userId,
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                quietHoursStart = LocalTime.of(21, 0),
                quietHoursEnd = LocalTime.of(6, 0),
            ),
        )
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs

        val saved =
            TogglePreferenceUseCase(repo, publisher).execute(
                userId,
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                false,
            )

        assertEquals(false, saved.enabled)
        assertEquals(LocalTime.of(21, 0), saved.quietHoursStart)
        assertEquals(LocalTime.of(6, 0), saved.quietHoursEnd)
        val payload = published.single().payload as PreferenceUpdatedPayload
        assertEquals(userId, payload.userId)
        assertEquals(false, payload.enabled)
        assertEquals("APPOINTMENT_REMINDER", payload.eventType)
    }

    @Test
    fun toggleInsertsAMissingRowWithNullQuietHours() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        every { publisher.publish(any()) } just runs

        val saved =
            TogglePreferenceUseCase(repo, publisher).execute(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.SMS,
                true,
            )

        assertEquals(true, saved.enabled)
        assertNull(saved.quietHoursStart)
        assertNull(saved.quietHoursEnd)
        assertEquals(saved, repo.findOne(userId, NotificationEventType.TEST_SCHEDULED, NotificationChannel.SMS))
    }

    @Test
    fun everyEventCarriesTheRevisionAndStateStoredByItsWrite() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        val upsert = UpsertPreferencesUseCase(repo, publisher)
        val toggle = TogglePreferenceUseCase(repo, publisher)
        val type = NotificationEventType.PAYMENT_DUE
        val channel = NotificationChannel.EMAIL

        upsert.execute(
            userId,
            listOf(preference(userId, type, channel, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0))),
        )
        toggle.execute(userId, type, channel, false)
        upsert.execute(
            userId,
            listOf(preference(userId, type, channel, enabled = true), preference(userId, type, channel, enabled = false)),
        )

        val payloads = published.map { it.payload as PreferenceUpdatedPayload }
        assertEquals(listOf(1L, 2L, 3L, 4L), payloads.map { it.revision })
        assertEquals(listOf(true, false, true, false), payloads.map { it.enabled })
        assertEquals(4L, repo.findOne(userId, type, channel)?.revision)
    }

    @Test
    fun snapshotPublishesEveryStoredRowWithItsCurrentRevisionAndState() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        repo.upsert(preference(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
        repo.upsert(preference(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = false))
        repo.upsert(preference(UUID.randomUUID(), NotificationEventType.TEST_REMINDER, NotificationChannel.SMS))

        val count = PublishPreferenceSnapshotUseCase(repo, publisher).execute()

        assertEquals(2, count)
        assertTrue(published.all { it.eventType == "preference.updated" })
        val payloads = published.map { it.payload as PreferenceUpdatedPayload }
        val optedOut = payloads.single { it.eventType == "PAYMENT_DUE" }
        assertEquals(2L, optedOut.revision)
        assertEquals(false, optedOut.enabled)
        assertEquals(1L, payloads.single { it.eventType == "TEST_REMINDER" }.revision)
    }

    @Test
    fun studentSeedWritesSevenEmailRowsAndASecondSeedDoesNotDuplicateThem() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()

        SeedDefaultPreferencesUseCase(repo).execute(userId, "STUDENT")
        SeedDefaultPreferencesUseCase(repo).execute(userId, "STUDENT")

        val rows = repo.findAllForUser(userId)
        assertEquals(7, rows.size)
        assertTrue(rows.all { it.channel == NotificationChannel.EMAIL && it.enabled && it.quietHoursStart == null })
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
    }

    @Test
    fun instructorSeedWritesTwoEmailRows() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()

        SeedDefaultPreferencesUseCase(repo).execute(userId, "INSTRUCTOR")

        val rows = repo.findAllForUser(userId)
        assertEquals(
            setOf(NotificationEventType.APPOINTMENT_CREATED, NotificationEventType.CLASS_SESSION_SCHEDULED),
            rows.map { it.eventType }.toSet(),
        )
        assertTrue(rows.all { it.channel == NotificationChannel.EMAIL && it.enabled })
    }

    @Test
    fun replayedSeedLeavesSavedOptOutQuietHoursAndRowCountUnchanged() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val seed = SeedDefaultPreferencesUseCase(repo)
        seed.execute(userId, "STUDENT")
        val optedOut =
            preference(
                userId,
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(21, 30),
                quietHoursEnd = LocalTime.of(6, 15),
            )
        val storedOptedOut = repo.upsert(optedOut)

        seed.execute(userId, "STUDENT")

        assertEquals(7, repo.findAllForUser(userId).size)
        assertEquals(
            storedOptedOut,
            repo.findOne(userId, NotificationEventType.APPOINTMENT_REMINDER, NotificationChannel.EMAIL),
        )
        val others =
            repo.findAllForUser(userId).filter { it.eventType != NotificationEventType.APPOINTMENT_REMINDER }
        assertEquals(6, others.size)
        assertTrue(others.all { it.enabled && it.quietHoursStart == null && it.quietHoursEnd == null })
    }

    @Test
    fun overlappingBulkEditsCompleteWhenTheKeyOrderDiffers() {
        val userId = UUID.randomUUID()
        val repo = RowLockPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        every { publisher.publish(any()) } just runs
        val useCase = UpsertPreferencesUseCase(repo, publisher)
        val appointment = preference(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, enabled = true)
        val reminder = preference(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, enabled = false)
        val failure = AtomicReference<Throwable>()

        val reverseOrder =
            Thread {
                try {
                    useCase.execute(userId, listOf(reminder, appointment))
                } catch (error: Throwable) {
                    failure.set(error)
                } finally {
                    repo.releaseCurrentThread()
                }
            }
        val keyOrder =
            Thread {
                try {
                    useCase.execute(userId, listOf(appointment, reminder))
                } catch (error: Throwable) {
                    failure.set(error)
                } finally {
                    repo.releaseCurrentThread()
                }
            }

        reverseOrder.start()
        keyOrder.start()
        reverseOrder.join(5_000)
        keyOrder.join(5_000)

        assertFalse(reverseOrder.isAlive)
        assertFalse(keyOrder.isAlive)
        failure.get()?.let { throw it }
        assertEquals(2, repo.findAllForUser(userId).size)
    }

    @Test
    fun aRepeatedKeyInOneBatchAppliesInRequestOrder() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        val first =
            preference(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, enabled = false)
        val other =
            preference(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, enabled = true)
        val second =
            preference(
                userId,
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                enabled = true,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )

        val saved = UpsertPreferencesUseCase(repo, publisher).execute(userId, listOf(first, other, second))

        assertEquals(listOf(false, true, true), saved.map { it.enabled })
        assertEquals(LocalTime.of(22, 0), saved[2].quietHoursStart)
        assertEquals(2L, saved[2].revision)
        assertEquals(1L, saved[1].revision)
        val reminderEvents =
            published.map { it.payload as PreferenceUpdatedPayload }.filter { it.eventType == "TEST_REMINDER" }
        assertEquals(listOf(1L, 2L), reminderEvents.map { it.revision })
        assertEquals(listOf(false, true), reminderEvents.map { it.enabled })
    }

    @Test
    fun lateSeedPreservesOptOutAndQuietHoursWhileFillingMissingDefaults() {
        val userId = UUID.randomUUID()
        val repo = InMemoryPreferenceRepository()
        val saved =
            preference(
                userId,
                NotificationEventType.PAYMENT_DUE,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )
        val storedSaved = repo.upsert(saved)

        SeedDefaultPreferencesUseCase(repo).execute(userId, "STUDENT")

        val rows = repo.findAllForUser(userId)
        assertEquals(7, rows.size)
        assertEquals(storedSaved, repo.findOne(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
        val filled = rows.filter { it.eventType != NotificationEventType.PAYMENT_DUE }
        assertEquals(6, filled.size)
        assertTrue(filled.all { it.channel == NotificationChannel.EMAIL && it.enabled && it.quietHoursStart == null })
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        val useCases =
            listOf(
                UpsertPreferencesUseCase::class.java,
                TogglePreferenceUseCase::class.java,
                PublishPreferenceSnapshotUseCase::class.java,
                SeedDefaultPreferencesUseCase::class.java,
                GetPreferenceMatrixUseCase::class.java,
            )
        val annotations =
            useCases.flatMap { useCase ->
                (useCase.declaredAnnotations.toList() + useCase.declaredMethods.flatMap { it.declaredAnnotations.toList() })
                    .map { "${useCase.simpleName} @${it.annotationClass.java.name}" }
            }
        val frameworkAnnotations = annotations.filter { it.contains(" @jakarta.") || it.contains(" @io.quarkus.") }

        assertTrue(frameworkAnnotations.isEmpty(), "framework annotations found: $frameworkAnnotations")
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

private class InMemoryPreferenceRepository : NotificationPreferenceRepository {
    private val rows = linkedMapOf<Triple<UUID, NotificationEventType, NotificationChannel>, NotificationPreference>()

    override fun upsert(preference: NotificationPreference): NotificationPreference {
        val key = Triple(preference.userId, preference.eventType, preference.channel)
        val stored = preference.copy(revision = (rows[key]?.revision ?: 0) + 1)
        rows[key] = stored
        return stored
    }

    override fun setEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference {
        val key = Triple(userId, eventType, channel)
        val existing = rows[key]
        val stored =
            existing?.copy(enabled = enabled, revision = existing.revision + 1)
                ?: NotificationPreference(userId, eventType, channel, enabled, revision = 1)
        rows[key] = stored
        return stored
    }

    override fun findAllPreferences() = rows.values.toList()

    override fun insertIfAbsent(preference: NotificationPreference): Boolean {
        val key = Triple(preference.userId, preference.eventType, preference.channel)
        return rows.putIfAbsent(key, preference.copy(revision = 1)) == null
    }

    override fun findAllForUser(userId: UUID) = rows.values.filter { it.userId == userId }

    override fun findOne(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = rows[Triple(userId, eventType, channel)]
}

/**
 * Holds an exclusive lock on each preference key until the calling thread releases it,
 * which is the commit of that batch. Two batches that lock the same keys in opposite
 * orders deadlock.
 */
private class RowLockPreferenceRepository : NotificationPreferenceRepository {
    private val monitor = ReentrantLock()
    private val changed = monitor.newCondition()
    private val holder = mutableMapOf<Triple<UUID, NotificationEventType, NotificationChannel>, Thread>()
    private val waitingFor = mutableMapOf<Thread, Triple<UUID, NotificationEventType, NotificationChannel>>()
    private val started = mutableSetOf<Thread>()
    private val rows = linkedMapOf<Triple<UUID, NotificationEventType, NotificationChannel>, NotificationPreference>()

    override fun upsert(preference: NotificationPreference): NotificationPreference {
        val key = Triple(preference.userId, preference.eventType, preference.channel)
        monitor.lock()
        try {
            val alreadyHeld = holder[key] == Thread.currentThread()
            awaitLock(key)
            if (!alreadyHeld) {
                holder[key] = Thread.currentThread()
                started += Thread.currentThread()
                changed.signalAll()
                if (holder.values.count { it == Thread.currentThread() } == 1) {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                    while (started.size < 2 && waitingFor.isEmpty() && System.nanoTime() < deadline) {
                        changed.awaitNanos(deadline - System.nanoTime())
                    }
                }
            }
            val stored = preference.copy(revision = (rows[key]?.revision ?: 0) + 1)
            rows[key] = stored
            return stored
        } finally {
            monitor.unlock()
        }
    }

    fun releaseCurrentThread() {
        monitor.lock()
        try {
            holder.entries.removeIf { it.value == Thread.currentThread() }
            waitingFor.remove(Thread.currentThread())
            changed.signalAll()
        } finally {
            monitor.unlock()
        }
    }

    override fun setEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference = throw UnsupportedOperationException()

    override fun findAllPreferences() = locked { rows.values.toList() }

    override fun insertIfAbsent(preference: NotificationPreference) = throw UnsupportedOperationException()

    override fun findAllForUser(userId: UUID) = locked { rows.values.filter { it.userId == userId } }

    override fun findOne(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = locked { rows[Triple(userId, eventType, channel)] }

    private fun awaitLock(key: Triple<UUID, NotificationEventType, NotificationChannel>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (true) {
            val owner = holder[key]
            if (owner == null || owner == Thread.currentThread()) {
                waitingFor.remove(Thread.currentThread())
                return
            }
            waitingFor[Thread.currentThread()] = key
            started += Thread.currentThread()
            changed.signalAll()
            if (deadlocked()) {
                throw IllegalStateException("deadlock")
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) {
                throw IllegalStateException("timed out waiting for preference row lock")
            }
            changed.awaitNanos(remaining)
        }
    }

    private fun deadlocked(): Boolean {
        val seen = mutableSetOf<Thread>()
        var cursor = Thread.currentThread()
        while (seen.add(cursor)) {
            val waitedKey = waitingFor[cursor] ?: return false
            val owner = holder[waitedKey] ?: return false
            if (owner == Thread.currentThread()) {
                return true
            }
            cursor = owner
        }
        return false
    }

    private fun <T> locked(read: () -> T): T {
        monitor.lock()
        try {
            return read()
        } finally {
            monitor.unlock()
        }
    }
}
