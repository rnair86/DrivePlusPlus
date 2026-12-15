package org.rnair.driveplusplus.notificationservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.repository.ClaimOutcome
import org.rnair.driveplusplus.notificationservice.core.repository.DeliveryClaim
import java.time.Instant
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
class PanacheNotificationRepositoriesTest {
    @Test
    @TestTransaction
    fun existsForIsPerUser() {
        val repo = PanacheNotificationLogRepository()
        val sourceEventId = UUID.randomUUID()
        val firstUser = UUID.randomUUID()
        val secondUser = UUID.randomUUID()
        repo.save(entry(sourceEventId, firstUser, Instant.parse("2026-10-22T12:00:00Z")))

        assertTrue(repo.existsFor(sourceEventId, firstUser, NotificationChannel.EMAIL))
        assertFalse(repo.existsFor(sourceEventId, secondUser, NotificationChannel.EMAIL))
    }

    @Test
    @TestTransaction
    fun historyFiltersOutOtherUsersAndDates() {
        val repo = PanacheNotificationLogRepository()
        val userId = UUID.randomUUID()
        val otherUserId = UUID.randomUUID()
        val sourceEventId = UUID.randomUUID()
        repo.save(entry(sourceEventId, userId, Instant.parse("2026-10-02T00:00:00Z")))
        repo.save(entry(UUID.randomUUID(), userId, Instant.parse("2026-10-20T00:00:00Z")))
        repo.save(entry(UUID.randomUUID(), otherUserId, Instant.parse("2026-10-20T00:00:00Z")))

        val rows =
            repo.history(
                userId,
                NotificationEventType.PAYMENT_DUE,
                Instant.parse("2026-10-10T00:00:00Z"),
                Instant.parse("2026-10-31T00:00:00Z"),
            )

        assertEquals(1, rows.size)
        assertEquals(userId, rows.single().userId)
        assertEquals(Instant.parse("2026-10-20T00:00:00Z"), rows.single().sentAt)
    }

    @Test
    @TestTransaction
    fun templateSaveUpdatesTheSameEventTypeAndChannel() {
        val repo = PanacheTemplateRepository()
        val first =
            repo.save(
                NotificationTemplate(
                    UUID.randomUUID(),
                    NotificationEventType.APPOINTMENT_CREATED,
                    NotificationChannel.EMAIL,
                    "First",
                    "Hi {{recipient}}",
                ),
            )
        val second =
            repo.save(
                NotificationTemplate(
                    UUID.randomUUID(),
                    NotificationEventType.APPOINTMENT_CREATED,
                    NotificationChannel.EMAIL,
                    "Second",
                    "Updated {{recipient}}",
                ),
            )

        assertEquals(first.id, second.id)
        assertEquals("Second", second.subjectTemplate)
        assertEquals("Updated {{recipient}}", repo.find(NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL)?.bodyTemplate)
    }

    @Test
    @TestTransaction
    fun isEnabledIsTrueWhenTheCacheRowIsMissing() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()

        assertTrue(repo.isEnabled(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL))

        repo.upsert(PreferenceCacheEntry(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, false))

        assertFalse(repo.isEnabled(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL))
    }

    @Test
    @TestTransaction
    fun anOlderRevisionArrivingAfterANewerOptOutCannotReEnable() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()

        assertTrue(repo.upsert(cacheEntry(userId, enabled = false, revision = 2)))
        assertFalse(repo.upsert(cacheEntry(userId, enabled = true, revision = 1)))

        assertEquals(false to 2L, stored(repo, userId))
        assertFalse(repo.isEnabled(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
    }

    @Test
    @TestTransaction
    fun replayingTheSameRevisionLeavesTheCacheUnchanged() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(cacheEntry(userId, enabled = false, revision = 2, quietHoursSpecified = false))

        assertFalse(repo.upsert(cacheEntry(userId, enabled = false, revision = 2, quietHoursSpecified = false)))
        assertFalse(repo.upsert(cacheEntry(userId, enabled = true, revision = 2, quietHoursSpecified = false)))

        assertEquals(false to 2L, stored(repo, userId))
    }

    @Test
    @TestTransaction
    fun aNewerRevisionReplacesAnOlderOne() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(cacheEntry(userId, enabled = true, revision = 1))

        assertTrue(repo.upsert(cacheEntry(userId, enabled = false, revision = 3)))

        assertEquals(false to 3L, stored(repo, userId))
    }

    @Test
    @TestTransaction
    fun aLegacyEventCannotOverwriteARevisionedEntry() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(cacheEntry(userId, enabled = false, revision = 1))

        assertFalse(repo.upsert(cacheEntry(userId, enabled = true, revision = 0)))

        assertEquals(false to 1L, stored(repo, userId))
    }

    @Test
    @TestTransaction
    fun legacyEventsStillApplyInArrivalOrderUntilTheKeyHoldsARevision() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()

        assertTrue(repo.upsert(cacheEntry(userId, enabled = false, revision = 0)))
        assertTrue(repo.upsert(cacheEntry(userId, enabled = true, revision = 0)))

        assertEquals(true to 0L, stored(repo, userId))
    }

    @Test
    @TestTransaction
    fun existingOptOutsSurviveTheMigrationAndAreReplacedOnlyByAuthoritativeRevisions() {
        val repo = PanachePreferenceCacheRepository()
        val optedOut = UUID.randomUUID()
        val staleEnabled = UUID.randomUUID()
        // Rows written before the revision column existed take the column default.
        listOf(optedOut to false, staleEnabled to true).forEach { (user, enabled) ->
            repo
                .getEntityManager()
                .createNativeQuery(
                    "INSERT INTO preference_cache (user_id, event_type, channel, enabled) VALUES (?1, 'PAYMENT_DUE', 'EMAIL', ?2)",
                ).setParameter(1, user)
                .setParameter(2, enabled)
                .executeUpdate()
        }
        assertEquals(false to 0L, stored(repo, optedOut))

        // A legacy re-enable cannot be told apart from the original opt-out write, so it still applies;
        // the producer snapshot (revision >= 1) is what makes the records authoritative afterwards.
        assertTrue(repo.upsert(cacheEntry(optedOut, enabled = false, revision = 1)))
        assertTrue(repo.upsert(cacheEntry(staleEnabled, enabled = false, revision = 1)))

        assertEquals(false to 1L, stored(repo, optedOut))
        assertEquals(false to 1L, stored(repo, staleEnabled))
        assertFalse(repo.upsert(cacheEntry(optedOut, enabled = true, revision = 0)))
        assertFalse(repo.isEnabled(optedOut, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
    }

    // Runtime incompatibility of mixed versions: an old producer changes state without advancing the
    // revision, so a snapshot at the same revision is ignored. This is why the rollout is a maintenance
    // cutover, and why roll-forward after an old-producer window must first bump revisions monotonically.
    @Test
    @TestTransaction
    fun aSnapshotAtAnUnchangedRevisionIsIgnoredUntilTheRevisionIsBumped() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(cacheEntry(userId, enabled = false, revision = 1, quietHoursSpecified = false))

        assertFalse(repo.upsert(cacheEntry(userId, enabled = true, revision = 1, quietHoursSpecified = false)))
        assertEquals(false to 1L, stored(repo, userId))

        assertTrue(repo.upsert(cacheEntry(userId, enabled = true, revision = 2, quietHoursSpecified = false)))
        assertEquals(true to 2L, stored(repo, userId))
    }

    @Test
    fun concurrentOutOfOrderDeliveriesLeaveTheHighestRevisionAndItsState() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        val revisions = (1L..24L).shuffled()
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        try {
            val futures =
                revisions.map { revision ->
                    pool.submit {
                        start.await()
                        // Odd revisions enable, even revisions disable, so the winner is identifiable by state.
                        QuarkusTransaction.requiringNew().run {
                            repo.upsert(cacheEntry(userId, enabled = revision % 2 == 1L, revision = revision))
                        }
                    }
                }
            start.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }

            val result = QuarkusTransaction.requiringNew().call { stored(repo, userId) }
            assertEquals(false to 24L, result)
        } finally {
            pool.shutdownNow()
            QuarkusTransaction.requiringNew().run { repo.delete("userId", userId) }
        }
    }

    @Test
    @TestTransaction
    fun aSpecifiedQuietHoursWindowIsStoredAndReadable() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()

        assertTrue(
            repo.upsert(
                cacheEntry(userId, enabled = true, revision = 1, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
            ),
        )

        val storedEntry = repo.find(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL)
        assertEquals(LocalTime.of(22, 0), storedEntry?.quietHoursStart)
        assertEquals(LocalTime.of(7, 0), storedEntry?.quietHoursEnd)
        assertEquals(LocalTime.of(22, 0) to LocalTime.of(7, 0), storedQuietHours(repo, userId))
    }

    @Test
    @TestTransaction
    fun aLegacyEventCannotClearStoredQuietHours() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(
            cacheEntry(userId, enabled = true, revision = 1, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
        )

        assertTrue(repo.upsert(cacheEntry(userId, enabled = false, revision = 2, quietHoursSpecified = false)))

        assertEquals(LocalTime.of(22, 0) to LocalTime.of(7, 0), storedQuietHours(repo, userId))
        assertFalse(repo.isEnabled(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
    }

    @Test
    @TestTransaction
    fun anExplicitClearRemovesStoredQuietHours() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(
            cacheEntry(userId, enabled = true, revision = 1, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
        )

        assertTrue(repo.upsert(cacheEntry(userId, enabled = true, revision = 2)))

        assertEquals(null to null, storedQuietHours(repo, userId))
    }

    @Test
    @TestTransaction
    fun anOlderRevisionCannotOverwriteANewerQuietHoursWindow() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        repo.upsert(
            cacheEntry(userId, enabled = true, revision = 3, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
        )

        assertFalse(
            repo.upsert(
                cacheEntry(userId, enabled = true, revision = 2, quietHoursStart = LocalTime.of(21, 0), quietHoursEnd = LocalTime.of(6, 0)),
            ),
        )

        assertEquals(LocalTime.of(22, 0) to LocalTime.of(7, 0), storedQuietHours(repo, userId))
    }

    @Test
    @TestTransaction
    fun aSnapshotAtTheSameRevisionFillsInTheSavedWindow() {
        val repo = PanachePreferenceCacheRepository()
        val userId = UUID.randomUUID()
        // The cache row was written before quiet hours were propagated, at the producer's current revision.
        repo.upsert(cacheEntry(userId, enabled = true, revision = 2))
        assertEquals(null to null, storedQuietHours(repo, userId))

        assertTrue(
            repo.upsert(
                cacheEntry(userId, enabled = true, revision = 2, quietHoursStart = LocalTime.of(22, 0), quietHoursEnd = LocalTime.of(7, 0)),
            ),
        )

        assertEquals(LocalTime.of(22, 0) to LocalTime.of(7, 0), storedQuietHours(repo, userId))
    }

    private fun cacheEntry(
        userId: UUID,
        enabled: Boolean,
        revision: Long,
        quietHoursStart: LocalTime? = null,
        quietHoursEnd: LocalTime? = null,
        quietHoursSpecified: Boolean = true,
    ) = PreferenceCacheEntry(
        userId,
        NotificationEventType.PAYMENT_DUE,
        NotificationChannel.EMAIL,
        enabled,
        revision,
        quietHoursStart,
        quietHoursEnd,
        quietHoursSpecified,
    )

    private fun storedQuietHours(
        repo: PanachePreferenceCacheRepository,
        userId: UUID,
    ): Pair<LocalTime?, LocalTime?> {
        val row =
            repo
                .getEntityManager()
                .createNativeQuery("SELECT quiet_hours_start, quiet_hours_end FROM preference_cache WHERE user_id = ?1")
                .setParameter(1, userId)
                .singleResult as Array<*>

        fun asLocalTime(value: Any?): LocalTime? =
            when (value) {
                null -> null
                is LocalTime -> value
                is java.sql.Time -> value.toLocalTime()
                else -> LocalTime.parse(value.toString())
            }
        return asLocalTime(row[0]) to asLocalTime(row[1])
    }

    private fun stored(
        repo: PanachePreferenceCacheRepository,
        userId: UUID,
    ): Pair<Boolean, Long> {
        val row =
            repo
                .getEntityManager()
                .createNativeQuery("SELECT enabled, revision FROM preference_cache WHERE user_id = ?1")
                .setParameter(1, userId)
                .singleResult as Array<*>
        return (row[0] as Boolean) to (row[1] as Number).toLong()
    }

    @Test
    @TestTransaction
    fun deferredRowsAreDueOrderedAndClaimedExactlyOnce() {
        val repo = PanacheNotificationLogRepository()
        val userId = UUID.randomUUID()
        val later =
            entry(UUID.randomUUID(), userId, Instant.parse("2026-06-02T03:00:00Z")).copy(
                status = DeliveryStatus.DEFERRED,
                nextAttemptAt = Instant.parse("2026-06-02T12:00:00Z"),
                templateValues = mapOf("sessionDate" to "2026-06-03"),
                relevantUntil = Instant.parse("2026-06-03T00:00:00Z"),
            )
        val sooner =
            entry(UUID.randomUUID(), userId, Instant.parse("2026-06-02T03:00:00Z")).copy(
                status = DeliveryStatus.DEFERRED,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                templateValues = mapOf("sessionDate" to "2026-06-04"),
            )
        repo.save(later)
        repo.save(sooner)

        val due = repo.dueDeferred(Instant.parse("2026-06-02T11:30:00Z"), 10, Instant.parse("2026-06-02T11:25:00Z"))
        assertEquals(listOf(sooner.id), due.map { it.id })

        val claimed = repo.claimDeferred(sooner.id, Instant.parse("2026-06-02T11:30:00Z"), Instant.parse("2026-06-02T11:25:00Z"))
        assertEquals(DeliveryStatus.CLAIMED, claimed?.status)
        assertEquals(Instant.parse("2026-06-02T11:30:00Z"), claimed?.claimedAt)
        assertEquals(null, repo.claimDeferred(sooner.id, Instant.parse("2026-06-02T11:30:00Z"), Instant.parse("2026-06-02T11:25:00Z")))
        assertEquals(null, repo.claimDeferred(later.id, Instant.parse("2026-06-02T11:30:00Z"), Instant.parse("2026-06-02T11:25:00Z")))

        val outcome =
            repo.withOwnedClaim(claimed!!.id, Instant.parse("2026-06-02T11:30:00Z"), java.time.Duration.ofHours(24)) { entry ->
                assertEquals(mapOf("sessionDate" to "2026-06-04"), entry.templateValues)
                ClaimOutcome(DeliveryStatus.SENT, "provider-1", null)
            }
        assertEquals(DeliveryStatus.SENT, outcome?.status)
        val stored = repo.history(userId, null, null, null).single { it.id == sooner.id }
        assertEquals(null, stored.nextAttemptAt)
    }

    @Test
    @TestTransaction
    fun deferredFieldsSurviveARoundTripThroughTheRepository() {
        val repo = PanacheNotificationLogRepository()
        val deferred =
            entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                status = DeliveryStatus.DEFERRED,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                templateValues = mapOf("sessionDate" to "2026-06-03", "startTime" to "09:00"),
                relevantUntil = Instant.parse("2026-06-03T14:00:00Z"),
            )
        repo.save(deferred)

        val stored = repo.dueDeferred(Instant.parse("2026-06-02T11:00:00Z"), 1, Instant.parse("2026-06-02T10:55:00Z")).single()
        assertEquals(deferred.id, stored.id)
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), stored.nextAttemptAt)
        assertEquals(deferred.templateValues, stored.templateValues)
        assertEquals(Instant.parse("2026-06-03T14:00:00Z"), stored.relevantUntil)
        assertEquals(deferred.providerKey, stored.providerKey)
    }

    @Test
    @TestTransaction
    fun anAbandonedDeferredClaimIsRecoveredOnceStale() {
        val repo = PanacheNotificationLogRepository()
        val abandoned =
            entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                status = DeliveryStatus.CLAIMED,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                claimedAt = Instant.parse("2026-06-02T11:00:00Z"),
                firstAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )
        repo.save(abandoned)

        // Fresh claim: not due for recovery yet.
        assertEquals(
            emptyList<UUID>(),
            repo.dueDeferred(Instant.parse("2026-06-02T11:04:00Z"), 10, Instant.parse("2026-06-02T10:59:00Z")).map { it.id },
        )
        // Stale claim: recovered, first-attempt time preserved.
        val due = repo.dueDeferred(Instant.parse("2026-06-02T11:06:00Z"), 10, Instant.parse("2026-06-02T11:01:00Z"))
        assertEquals(listOf(abandoned.id), due.map { it.id })
        val reclaimed =
            repo.claimDeferred(abandoned.id, Instant.parse("2026-06-02T11:06:00Z"), Instant.parse("2026-06-02T11:01:00Z"))
        assertEquals(DeliveryStatus.CLAIMED, reclaimed?.status)
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), reclaimed?.firstAttemptAt)
        assertEquals(Instant.parse("2026-06-02T11:06:00Z"), reclaimed?.claimedAt)
    }

    @Test
    @TestTransaction
    fun expiringDeferredAppointmentRemindersOnlyTouchesTheSupersededSchedule() {
        val repo = PanacheNotificationLogRepository()
        val appointmentId = UUID.randomUUID()
        val oldStart = Instant.parse("2026-06-02T14:00:00Z")

        fun reminder(
            subject: UUID,
            relevantUntil: Instant,
            status: DeliveryStatus = DeliveryStatus.DEFERRED,
        ) = entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
            eventType = NotificationEventType.APPOINTMENT_REMINDER,
            channel = NotificationChannel.EMAIL,
            status = status,
            providerMessageId = null,
            appointmentId = subject,
            relevantUntil = relevantUntil,
            nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
        )
        val superseded = reminder(appointmentId, oldStart)
        val movedAgain = reminder(appointmentId, oldStart.plusSeconds(3600))
        val otherAppointment = reminder(UUID.randomUUID(), oldStart)
        val alreadySent = reminder(appointmentId, oldStart, DeliveryStatus.SENT)
        listOf(superseded, movedAgain, otherAppointment, alreadySent).forEach(repo::save)

        val expired =
            repo.expireDeferredAppointmentReminders(
                appointmentId,
                oldStart,
                Instant.parse("2026-06-02T13:00:00Z"),
                superseded.sourceEventId,
            )

        assertEquals(1, expired)
        // The expiry ran in its own transaction; drop this test's persistence context to reload.
        repo.getEntityManager().clear()
        val byId = repo.history(null, NotificationEventType.APPOINTMENT_REMINDER, null, null).associateBy { it.id }
        assertEquals(DeliveryStatus.EXPIRED, byId[superseded.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[movedAgain.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[otherAppointment.id]?.status)
        assertEquals(DeliveryStatus.SENT, byId[alreadySent.id]?.status)
        assertEquals(appointmentId, byId[movedAgain.id]?.appointmentId)
    }

    @Test
    @TestTransaction
    fun aSupersessionWithoutAReminderEventIdExpiresNothing() {
        val repo = PanacheNotificationLogRepository()
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val movedAt = Instant.parse("2026-06-02T13:00:00Z")
        val issuedAfterTheMove =
            entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                eventType = NotificationEventType.APPOINTMENT_REMINDER,
                status = DeliveryStatus.DEFERRED,
                providerMessageId = null,
                appointmentId = appointmentId,
                relevantUntil = start,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                sourceOccurredAt = Instant.parse("2026-06-02T15:00:00Z"),
            )
        repo.save(issuedAfterTheMove)

        // No supersession names this reminder, and (since V14) none can be recorded without one.
        assertEquals(
            false,
            repo.isAppointmentReminderSuperseded(appointmentId, start, Instant.parse("2026-06-02T15:00:00Z"), UUID.randomUUID()),
        )
        assertEquals(
            false,
            repo.isAppointmentReminderSuperseded(
                appointmentId,
                start,
                Instant.parse("2026-06-02T12:00:00Z"),
                issuedAfterTheMove.sourceEventId,
            ),
        )
        assertEquals(0, repo.expireDeferredAppointmentReminders(appointmentId, start, movedAt, null))
        repo.getEntityManager().clear()
        val stored = repo.history(null, NotificationEventType.APPOINTMENT_REMINDER, null, null).single { it.id == issuedAfterTheMove.id }
        assertEquals(DeliveryStatus.DEFERRED, stored.status)
        assertEquals(Instant.parse("2026-06-02T15:00:00Z"), stored.sourceOccurredAt)
    }

    @Test
    @TestTransaction
    fun supersessionByReminderEventIdIgnoresClockOrder() {
        val repo = PanacheNotificationLogRepository()
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val supersededEventId = UUID.randomUUID()
        val row =
            entry(supersededEventId, UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                eventType = NotificationEventType.APPOINTMENT_REMINDER,
                status = DeliveryStatus.DEFERRED,
                providerMessageId = null,
                appointmentId = appointmentId,
                relevantUntil = start,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                sourceOccurredAt = Instant.parse("2026-06-02T15:00:00Z"),
            )
        repo.save(row)
        repo.recordAppointmentReminderSupersession(appointmentId, start, Instant.parse("2026-06-02T13:00:00Z"), supersededEventId)

        assertEquals(
            true,
            repo.isAppointmentReminderSuperseded(appointmentId, start, Instant.parse("2026-06-02T15:00:00Z"), supersededEventId),
        )
        assertEquals(
            false,
            repo.isAppointmentReminderSuperseded(appointmentId, start, Instant.parse("2026-06-02T10:00:00Z"), UUID.randomUUID()),
        )
        assertEquals(
            1,
            repo.expireDeferredAppointmentReminders(appointmentId, start, Instant.parse("2026-06-02T13:00:00Z"), supersededEventId),
        )
    }

    @Test
    @TestTransaction
    fun twoSupersessionsAtTheSameTimestampForDifferentRemindersBothRecord() {
        val repo = PanacheNotificationLogRepository()
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val at = Instant.parse("2026-06-02T13:00:00Z")
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()

        repo.recordAppointmentReminderSupersession(appointmentId, start, at, first)
        repo.recordAppointmentReminderSupersession(appointmentId, start, at, second)

        assertEquals(true, repo.isAppointmentReminderSuperseded(appointmentId, start, at, first))
        assertEquals(true, repo.isAppointmentReminderSuperseded(appointmentId, start, at, second))
    }

    @Test
    @TestTransaction
    fun beginClaimPersistsTheReminderMetadataTheSendTimeRecheckReads() {
        val repo = PanacheNotificationLogRepository()
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val draft =
            entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                eventType = NotificationEventType.APPOINTMENT_REMINDER,
                status = DeliveryStatus.CLAIMED,
                providerMessageId = null,
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )

        val claim = repo.beginClaim(draft, Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(DeliveryStatus.CLAIMED, (claim as DeliveryClaim.Ready).entry.status)
        repo.getEntityManager().clear()
        val outcome =
            repo.withOwnedClaim(draft.id, Instant.parse("2026-06-02T11:00:00Z"), java.time.Duration.ofHours(24)) { owned ->
                assertEquals(start, owned.relevantUntil)
                assertEquals(appointmentId, owned.appointmentId)
                assertEquals(Instant.parse("2026-06-02T10:00:00Z"), owned.sourceOccurredAt)
                ClaimOutcome(DeliveryStatus.EXPIRED, null, null, null)
            }
        assertEquals(DeliveryStatus.EXPIRED, outcome?.status)
    }

    @Test
    @TestTransaction
    fun expiringDeferredTestRemindersOnlyTouchesTheSupersededSchedule() {
        val repo = PanacheNotificationLogRepository()
        val testId = UUID.randomUUID()
        val oldStart = Instant.parse("2026-06-02T14:00:00Z")

        fun reminder(
            subject: UUID,
            relevantUntil: Instant,
            status: DeliveryStatus = DeliveryStatus.DEFERRED,
            sourceEventId: UUID = UUID.randomUUID(),
        ) = entry(sourceEventId, UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
            eventType = NotificationEventType.TEST_REMINDER,
            channel = NotificationChannel.EMAIL,
            status = status,
            providerMessageId = null,
            testId = subject,
            relevantUntil = relevantUntil,
            nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
        )
        val superseded = reminder(testId, oldStart)
        val claimed = reminder(testId, oldStart, DeliveryStatus.CLAIMED, superseded.sourceEventId)
        val movedAgain = reminder(testId, oldStart.plusSeconds(3600))
        val otherTest = reminder(UUID.randomUUID(), oldStart)
        val alreadySent = reminder(testId, oldStart, DeliveryStatus.SENT)
        listOf(superseded, claimed, movedAgain, otherTest, alreadySent).forEach(repo::save)

        val expired =
            repo.expireDeferredTestReminders(
                testId,
                oldStart,
                Instant.parse("2026-06-02T13:00:00Z"),
                superseded.sourceEventId,
            )

        assertEquals(2, expired)
        // The expiry ran in its own transaction; drop this test's persistence context to reload.
        repo.getEntityManager().clear()
        val byId = repo.history(null, NotificationEventType.TEST_REMINDER, null, null).associateBy { it.id }
        assertEquals(DeliveryStatus.EXPIRED, byId[superseded.id]?.status)
        assertEquals(DeliveryStatus.EXPIRED, byId[claimed.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[movedAgain.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[otherTest.id]?.status)
        assertEquals(DeliveryStatus.SENT, byId[alreadySent.id]?.status)
        assertEquals(testId, byId[movedAgain.id]?.testId)
    }

    @Test
    @TestTransaction
    fun testSupersessionByReminderEventIdIgnoresClockOrder() {
        val repo = PanacheNotificationLogRepository()
        val testId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val supersededEventId = UUID.randomUUID()
        val row =
            entry(supersededEventId, UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                eventType = NotificationEventType.TEST_REMINDER,
                status = DeliveryStatus.DEFERRED,
                providerMessageId = null,
                testId = testId,
                relevantUntil = start,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                sourceOccurredAt = Instant.parse("2026-06-02T15:00:00Z"),
            )
        repo.save(row)
        repo.recordTestReminderSupersession(testId, start, Instant.parse("2026-06-02T13:00:00Z"), supersededEventId)

        assertEquals(
            true,
            repo.isTestReminderSuperseded(testId, start, Instant.parse("2026-06-02T15:00:00Z"), supersededEventId),
        )
        assertEquals(
            false,
            repo.isTestReminderSuperseded(testId, start, Instant.parse("2026-06-02T10:00:00Z"), UUID.randomUUID()),
        )
        assertEquals(
            1,
            repo.expireDeferredTestReminders(testId, start, Instant.parse("2026-06-02T13:00:00Z"), supersededEventId),
        )
        assertEquals(
            0,
            repo.expireDeferredTestReminders(testId, start, Instant.parse("2026-06-02T13:00:00Z"), null),
        )
    }

    @Test
    @TestTransaction
    fun twoTestSupersessionsAtTheSameTimestampForDifferentRemindersBothRecord() {
        val repo = PanacheNotificationLogRepository()
        val testId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val at = Instant.parse("2026-06-02T13:00:00Z")
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()

        repo.recordTestReminderSupersession(testId, start, at, first)
        repo.recordTestReminderSupersession(testId, start, at, second)

        assertEquals(true, repo.isTestReminderSuperseded(testId, start, at, first))
        assertEquals(true, repo.isTestReminderSuperseded(testId, start, at, second))
    }

    @Test
    @TestTransaction
    fun beginClaimPersistsTheTestReminderMetadataTheSendTimeRecheckReads() {
        val repo = PanacheNotificationLogRepository()
        val testId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val draft =
            entry(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-06-02T03:00:00Z")).copy(
                eventType = NotificationEventType.TEST_REMINDER,
                status = DeliveryStatus.CLAIMED,
                providerMessageId = null,
                testId = testId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )

        val claim = repo.beginClaim(draft, Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(DeliveryStatus.CLAIMED, (claim as DeliveryClaim.Ready).entry.status)
        repo.getEntityManager().clear()
        val outcome =
            repo.withOwnedClaim(draft.id, Instant.parse("2026-06-02T11:00:00Z"), java.time.Duration.ofHours(24)) { owned ->
                assertEquals(start, owned.relevantUntil)
                assertEquals(testId, owned.testId)
                assertEquals(Instant.parse("2026-06-02T10:00:00Z"), owned.sourceOccurredAt)
                ClaimOutcome(DeliveryStatus.EXPIRED, null, null, null)
            }
        assertEquals(DeliveryStatus.EXPIRED, outcome?.status)
    }

    private fun entry(
        sourceEventId: UUID,
        userId: UUID,
        sentAt: Instant,
    ) = NotificationLogEntry(
        id = UUID.randomUUID(),
        userId = userId,
        sourceEventId = sourceEventId,
        eventType = NotificationEventType.PAYMENT_DUE,
        channel = NotificationChannel.EMAIL,
        status = DeliveryStatus.SENT,
        providerMessageId = "provider-1",
        sentAt = sentAt,
        errorMessage = null,
    )
}
