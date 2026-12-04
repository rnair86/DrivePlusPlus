package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.repository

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
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.SeedDefaultPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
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
            preference(userId, NotificationEventType.PAYMENT_OVERDUE, NotificationChannel.EMAIL),
            repo.findOne(userId, NotificationEventType.PAYMENT_OVERDUE, NotificationChannel.EMAIL),
        )
        assertEquals(saved, repo.findOne(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL))
        assertEquals(2, repo.findAllForUser(userId).size)
    }

    @Test
    fun concurrentSeedDoesNotOverwriteACommittedExplicitPreference() {
        val repo = PanacheNotificationPreferenceRepository()
        val seed = SeedDefaultPreferencesUseCase(repo)
        val userId = UUID.randomUUID()
        val saved =
            preference(
                userId,
                NotificationEventType.APPOINTMENT_CREATED,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )
        val explicitCommitted = CountDownLatch(1)
        val explicitFailure = AtomicReference<Throwable>()
        val seedFailure = AtomicReference<Throwable>()

        val explicitThread =
            Thread({
                try {
                    QuarkusTransaction.requiringNew().run {
                        repo.upsert(saved)
                    }
                } catch (failure: Throwable) {
                    explicitFailure.set(failure)
                } finally {
                    explicitCommitted.countDown()
                }
            }, "explicit-preference")

        val seedThread =
            Thread({
                try {
                    if (!explicitCommitted.await(10, TimeUnit.SECONDS)) {
                        throw IllegalStateException("timed out waiting for the explicit preference")
                    }
                    explicitFailure.get()?.let { throw it }
                    QuarkusTransaction.requiringNew().run {
                        seed.execute(userId, "STUDENT")
                    }
                } catch (failure: Throwable) {
                    seedFailure.set(failure)
                }
            }, "seed-defaults")

        explicitThread.start()
        seedThread.start()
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
        assertEquals(saved, rows.single { it.eventType == NotificationEventType.APPOINTMENT_CREATED })
        assertTrue(
            rows
                .filter { it.eventType != NotificationEventType.APPOINTMENT_CREATED }
                .all { it.channel == NotificationChannel.EMAIL && it.enabled && it.quietHoursStart == null && it.quietHoursEnd == null },
        )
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
