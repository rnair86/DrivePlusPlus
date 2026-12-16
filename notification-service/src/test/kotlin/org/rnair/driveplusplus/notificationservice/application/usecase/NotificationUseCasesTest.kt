package org.rnair.driveplusplus.notificationservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import org.rnair.driveplusplus.notificationservice.core.models.SendResult
import org.rnair.driveplusplus.notificationservice.core.repository.ClaimOutcome
import org.rnair.driveplusplus.notificationservice.core.repository.DeliveryClaim
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class NotificationUseCasesTest {
    @Test
    fun sendsEmailAndPublishesSent() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.SENT, entry.status)
        assertEquals("provider-1", entry.providerMessageId)
        assertEquals("Hi student@example.com", entry.let { harness.sender.bodies.single() })
        val payload = harness.published.single().payload as NotificationOutcomePayload
        assertEquals("notification.sent", harness.published.single().eventType)
        assertEquals("provider-1", payload.providerMessageId)
        assertEquals(listOf(NotificationChannel.EMAIL), harness.sender.channels)
    }

    @Test
    fun secondPassForTheSameUserPublishesNothing() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))
        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))

        assertEquals(1, harness.logs.entries.size)
        assertEquals(1, harness.published.size)
    }

    @Test
    fun disabledPreferenceIsSuppressedAndPublishesNothing() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.disabled.add(Triple(recipient.userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))

        harness.process.execute(harness.sourceEventId, NotificationEventType.PAYMENT_DUE, listOf(recipient))

        assertEquals(
            DeliveryStatus.SUPPRESSED_BY_PREFERENCE,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.published.isEmpty())
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun classSessionMessageUsesTimingAndSkipsAnOptOut() {
        val harness = harness(SendResult(true, "provider-1", null))
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d211")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d212")
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.CLASS_SESSION_SCHEDULED,
                NotificationChannel.EMAIL,
                "Class scheduled",
                "Hi {{recipient}}, a class is scheduled for {{sessionDate}} from {{startTime}} to {{endTime}}.",
            ),
        )
        harness.cache.disabled.add(Triple(studentId, NotificationEventType.CLASS_SESSION_SCHEDULED, NotificationChannel.EMAIL))
        harness.lookup.byUser[instructorId] = EmailLookup.Found("instructor@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.CLASS_SESSION_SCHEDULED,
            listOf(Recipient(studentId, ""), Recipient(instructorId, "")),
            mapOf("sessionDate" to "2026-11-03", "startTime" to "09:00", "endTime" to "11:00"),
        )

        assertEquals(
            listOf("Hi instructor@example.com, a class is scheduled for 2026-11-03 from 09:00 to 11:00."),
            harness.sender.bodies,
        )
        assertEquals(
            DeliveryStatus.SUPPRESSED_BY_PREFERENCE,
            harness.logs.entries
                .single { it.userId == studentId }
                .status,
        )
        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single { it.userId == instructorId }
                .status,
        )
    }

    @Test
    fun missingTemplateIsAVisibleConfigurationFailureAndIsNotRetried() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.rows.clear()
        val userId = UUID.randomUUID()

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "student@example.com")),
        )
        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "student@example.com")),
        )

        assertTrue(harness.sender.addresses.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals("template unavailable for TEST_SCHEDULED on EMAIL", entry.errorMessage)
        assertFalse(entry.errorMessage!!.contains("@"))
        assertEquals(null, entry.nextAttemptAt)
        assertEquals("notification.failed", harness.published.single().eventType)
        val visible =
            GetNotificationHistoryUseCase(harness.logs).execute(userId, NotificationEventType.TEST_SCHEDULED, null, null)
        assertEquals("template unavailable for TEST_SCHEDULED on EMAIL", visible.single().errorMessage)
    }

    @Test
    fun failedSendPublishesFailed() {
        val harness = harness(SendResult(false, null, "mailbox full"))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(harness.sourceEventId, NotificationEventType.PAYMENT_OVERDUE, listOf(recipient))

        assertEquals(
            DeliveryStatus.FAILED,
            harness.logs.entries
                .single()
                .status,
        )
        assertEquals(
            "mailbox full",
            harness.logs.entries
                .single()
                .errorMessage,
        )
        val payload = harness.published.single().payload as NotificationOutcomePayload
        assertEquals("notification.failed", harness.published.single().eventType)
        assertEquals("mailbox full", payload.error)
    }

    @Test
    fun twoRecipientsBothSend() {
        val harness = harness(SendResult(true, "provider-1", null))
        val student = Recipient(UUID.randomUUID(), "student")
        val instructor = Recipient(UUID.randomUUID(), "instructor")

        harness.process.execute(harness.sourceEventId, NotificationEventType.APPOINTMENT_CREATED, listOf(student, instructor))

        assertEquals(
            setOf(student.userId, instructor.userId),
            harness.logs.entries
                .map { it.userId }
                .toSet(),
        )
        assertEquals(2, harness.published.size)
        assertEquals(listOf(NotificationChannel.EMAIL, NotificationChannel.EMAIL), harness.sender.channels)
    }

    @Test
    fun sendsTheAddressFromTheLookupRatherThanTheUserId() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Found("current@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, userId.toString())),
        )

        assertEquals(listOf("current@example.com"), harness.sender.addresses)
        assertEquals("Hi current@example.com", harness.sender.bodies.single())
        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single()
                .status,
        )
    }

    @Test
    fun missingAddressIsAFailedDeliveryAndDoesNotCallTheSender() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Missing

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, userId.toString())),
        )

        assertTrue(harness.sender.addresses.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals(ProcessDomainEventUseCase.ADDRESS_UNAVAILABLE, entry.errorMessage)
        assertFalse(entry.errorMessage!!.contains("@"))
        assertEquals("notification.failed", harness.published.single().eventType)
    }

    @Test
    fun unusableAddressIsAFailedDeliveryAndDoesNotCallTheSender() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Found("not-an-email")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "")),
        )

        assertTrue(harness.sender.addresses.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals(ProcessDomainEventUseCase.ADDRESS_UNAVAILABLE, entry.errorMessage)
        assertEquals("notification.failed", harness.published.single().eventType)
    }

    @Test
    fun temporaryProviderFailureSchedulesOneRetryAndRecoversOnTheSameRecord() {
        val logs = InMemoryNotificationLog()
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        every { publisher.publish(capture(published)) } just runs
        var nextResult = SendResult(false, null, "email provider temporarily unavailable", retryable = true)
        val keys = mutableListOf<UUID>()
        val sender =
            object : NotificationSender {
                override fun send(
                    channel: NotificationChannel,
                    recipient: String,
                    subject: String?,
                    body: String,
                    providerKey: UUID,
                ): SendResult {
                    keys += providerKey
                    return nextResult
                }
            }
        val preferences = InMemoryPreferenceCache()
        val templates = templatesForRecovery()
        val lookup = ScriptedEmailLookup()
        val zone = ZoneId.of("America/New_York")
        val process =
            ProcessDomainEventUseCase(preferences, templates, logs, sender, publisher, lookup, Duration.ofHours(24), zone)
        val deferred =
            ProcessDeferredDeliveriesUseCase(preferences, templates, logs, sender, publisher, lookup, Duration.ofHours(24), zone)
        val sourceEventId = UUID.randomUUID()
        val recipient = Recipient(UUID.randomUUID(), "")

        process.execute(sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient), now = Instant.parse("2026-06-02T15:00:00Z"))

        val scheduled = logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, scheduled.status)
        assertEquals(Instant.parse("2026-06-02T15:01:00Z"), scheduled.nextAttemptAt)
        assertEquals(1, scheduled.attemptCount)
        assertEquals(Instant.parse("2026-06-02T15:00:00Z"), scheduled.firstAttemptAt)
        assertTrue(published.isEmpty())
        assertEquals(1, keys.size)

        deferred.execute(now = Instant.parse("2026-06-02T15:00:30Z"))
        assertEquals(1, keys.size)

        nextResult = SendResult(true, "re_recovered_1", null)
        deferred.execute(now = Instant.parse("2026-06-02T15:01:00Z"))

        assertEquals(2, keys.size)
        assertEquals(keys[0], keys[1])
        val entry = logs.entries.single()
        assertEquals(DeliveryStatus.SENT, entry.status)
        assertEquals("re_recovered_1", entry.providerMessageId)
        assertEquals("notification.sent", published.single().eventType)
    }

    @Test
    fun unavailableLookupSchedulesARetryWithoutSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Unavailable

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "student@example.com")),
            now = Instant.parse("2026-06-02T15:00:00Z"),
        )

        assertTrue(harness.sender.addresses.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T15:01:00Z"), entry.nextAttemptAt)
        assertEquals(1, entry.attemptCount)
        assertEquals("recipient lookup unavailable", entry.errorMessage)
        assertFalse(entry.errorMessage!!.contains("@"))
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun unavailableLookupForALaterRecipientStillSendsTheEarlierOne() {
        val harness = harness(SendResult(true, "provider-1", null))
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        harness.lookup.byUser[first] = EmailLookup.Found("first@example.com")
        harness.lookup.byUser[second] = EmailLookup.Unavailable

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.APPOINTMENT_CREATED,
            listOf(Recipient(first, ""), Recipient(second, "")),
            now = Instant.parse("2026-06-02T15:00:00Z"),
        )

        assertEquals(listOf("first@example.com"), harness.sender.addresses)
        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single { it.userId == first }
                .status,
        )
        val retry = harness.logs.entries.single { it.userId == second }
        assertEquals(DeliveryStatus.DEFERRED, retry.status)
        assertEquals(Instant.parse("2026-06-02T15:01:00Z"), retry.nextAttemptAt)
        assertEquals("recipient lookup unavailable", retry.errorMessage)
    }

    @Test
    fun rejectedLookupIsAFailedDeliveryAndDoesNotThrow() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Rejected

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "")),
        )

        assertTrue(harness.sender.addresses.isEmpty())
        assertEquals(
            ProcessDomainEventUseCase.LOOKUP_REJECTED,
            harness.logs.entries
                .single()
                .errorMessage,
        )
        assertEquals(
            DeliveryStatus.FAILED,
            harness.logs.entries
                .single()
                .status,
        )
    }

    @Test
    fun crashAfterProviderAcceptanceRecoversTheSameKeyAndAcceptsOnce() {
        val logs = InMemoryNotificationLog()
        val sender = AcceptOnceSender()
        val publisher = mockk<DomainEventPublisher>()
        every { publisher.publish(any()) } just runs
        val process =
            ProcessDomainEventUseCase(
                InMemoryPreferenceCache(),
                templatesForRecovery(),
                logs,
                sender,
                publisher,
                ScriptedEmailLookup(),
                Duration.ofHours(24),
                ZoneId.of("America/New_York"),
            )
        val recipient = Recipient(UUID.randomUUID(), "")
        val sourceEventId = UUID.randomUUID()

        assertThrows<IllegalStateException> {
            process.execute(sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))
        }
        assertEquals(DeliveryStatus.CLAIMED, logs.entries.single().status)
        val providerKey = logs.entries.single().providerKey

        sender.crashAfterAccept = false
        process.execute(sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))

        assertEquals(listOf(providerKey, providerKey), sender.attempts)
        assertEquals(setOf(providerKey), sender.accepted)
        assertEquals(DeliveryStatus.SENT, logs.entries.single().status)
    }

    @Test
    fun anExpiredDedupWindowRecordsUncertaintyWithoutSendingAgain() {
        val harness = harness(SendResult(true, "provider-1", null), Duration.ofMinutes(10))
        val recipient = Recipient(UUID.randomUUID(), "")
        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))
        val claimed = harness.logs.entries.single()
        harness.logs.entries[0] =
            claimed.copy(status = DeliveryStatus.CLAIMED, claimedAt = Instant.now().minus(Duration.ofMinutes(11)))
        harness.sender.keys.clear()

        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient))

        assertTrue(harness.sender.keys.isEmpty())
        assertEquals(
            DeliveryStatus.UNCERTAIN,
            harness.logs.entries
                .single()
                .status,
        )
    }

    @Test
    fun cacheUpsertChangesIsEnabled() {
        val cache = InMemoryPreferenceCache()
        val userId = UUID.randomUUID()

        assertTrue(cache.isEnabled(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))
        UpdatePreferenceCacheUseCase(cache).execute(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, false, 1)

        assertFalse(cache.isEnabled(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))
    }

    @Test
    fun deliveryInsideQuietHoursIsDeferredUntilTheWindowEnds() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.upsert(
            PreferenceCacheEntry(
                recipient.userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )
        val relevantUntil = Instant.parse("2026-06-03T00:00:00Z")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(recipient),
            templateValues = mapOf("sessionDate" to "2026-06-03"),
            relevantUntil = relevantUntil,
            now = Instant.parse("2026-06-02T03:00:00Z"),
        )

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), entry.nextAttemptAt)
        assertEquals(mapOf("sessionDate" to "2026-06-03"), entry.templateValues)
        assertEquals(relevantUntil, entry.relevantUntil)
        assertTrue(harness.sender.channels.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun deliveryOutsideQuietHoursStillSends() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.upsert(
            PreferenceCacheEntry(
                recipient.userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(recipient),
            now = Instant.parse("2026-06-02T16:00:00Z"),
        )

        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single()
                .status,
        )
        assertEquals(1, harness.published.size)
    }

    @Test
    fun repeatedEventWhileDeferredDoesNotSendOrDuplicate() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.upsert(
            PreferenceCacheEntry(
                recipient.userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )
        val now = Instant.parse("2026-06-02T03:00:00Z")

        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient), now = now)
        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(recipient), now = now)

        assertEquals(1, harness.logs.entries.size)
        assertEquals(
            DeliveryStatus.DEFERRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun disabledPreferenceIsSuppressedEvenInsideQuietHours() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.upsert(
            PreferenceCacheEntry(
                recipient.userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                false,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(recipient),
            now = Instant.parse("2026-06-02T03:00:00Z"),
        )

        assertEquals(
            DeliveryStatus.SUPPRESSED_BY_PREFERENCE,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun dueDeferredRowSendsWithStoredValuesAndTheSameProviderKey() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                "Reminder",
                "Starts {{sessionDate}}",
            ),
        )
        val userId = UUID.randomUUID()
        val providerKey = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_REMINDER,
                providerKey,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                templateValues = mapOf("sessionDate" to "2026-06-03"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.SENT, entry.status)
        assertEquals(listOf(providerKey), harness.sender.keys)
        assertEquals(listOf("Starts 2026-06-03"), harness.sender.bodies)
        assertEquals("notification.sent", harness.published.single().eventType)
    }

    @Test
    fun notYetDueDeferredRowIsLeftAlone() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T10:00:00Z"))

        assertEquals(
            DeliveryStatus.DEFERRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun deferredRowIsSuppressedWhenThePreferenceWasDisabledSince() {
        val harness = harness(SendResult(true, "provider-9", null))
        val userId = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )
        harness.cache.upsert(
            PreferenceCacheEntry(userId, NotificationEventType.TEST_SCHEDULED, NotificationChannel.EMAIL, false, 2),
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.SUPPRESSED_BY_PREFERENCE,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun deferredRowReDefersWhenQuietHoursChanged() {
        val harness = harness(SendResult(true, "provider-9", null))
        val userId = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                templateValues = mapOf("sessionDate" to "2026-06-03"),
            )
        harness.cache.upsert(
            PreferenceCacheEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                2,
                java.time.LocalTime.of(6, 0),
                java.time.LocalTime.of(8, 0),
                true,
            ),
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T12:00:00Z"), entry.nextAttemptAt)
        assertEquals(mapOf("sessionDate" to "2026-06-03"), entry.templateValues)
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun staleReminderExpiresInsteadOfSending() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_REMINDER,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
                relevantUntil = Instant.parse("2026-06-02T10:00:00Z"),
            ).copy(attemptCount = 2, firstAttemptAt = Instant.parse("2026-06-02T09:00:00Z"))

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertEquals(
            2,
            harness.logs.entries
                .single()
                .attemptCount,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun aSecondDeferredRunAfterSendingDoesNotSendAgain() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )
        val now = Instant.parse("2026-06-02T11:00:00Z")

        harness.deferred.execute(now = now)
        harness.deferred.execute(now = now)

        assertEquals(1, harness.sender.keys.size)
        assertEquals(1, harness.published.size)
    }

    @Test
    fun retryableProviderFailureReDefersForOneMinuteLater() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T11:01:00Z"), entry.nextAttemptAt)
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun fifthTemporaryFailureIsFinalAndIsNotSentAgain() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(attemptCount = 4, firstAttemptAt = Instant.parse("2026-06-02T10:30:00Z"))

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals(5, entry.attemptCount)
        assertEquals(null, entry.nextAttemptAt)
        assertEquals("provider down", entry.errorMessage)
        assertEquals("notification.failed", harness.published.single().eventType)

        harness.deferred.execute(now = Instant.parse("2026-06-02T12:00:00Z"))

        assertEquals(1, harness.sender.keys.size)
    }

    @Test
    fun temporaryFailureAfterOneHourIsFinal() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:01:00Z"),
            ).copy(
                attemptCount = 1,
                firstAttemptAt = Instant.parse("2026-06-02T10:00:00Z"),
                retryBudgetStartedAt = Instant.parse("2026-06-02T10:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:01:00Z"))

        assertTrue(harness.sender.keys.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals(1, entry.attemptCount)
        assertEquals(null, entry.nextAttemptAt)
        assertEquals("retry window elapsed", entry.errorMessage)
        assertEquals(Instant.parse("2026-06-02T10:00:00Z"), entry.firstAttemptAt)
        assertEquals("notification.failed", harness.published.single().eventType)
    }

    @Test
    fun overdueRetryDuringQuietHoursIsFinalAndDoesNotLookUp() {
        val harness = harness(SendResult(true, "provider-9", null))
        val userId = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:01:00Z"),
            ).copy(
                attemptCount = 1,
                firstAttemptAt = Instant.parse("2026-06-02T10:00:00Z"),
                retryBudgetStartedAt = Instant.parse("2026-06-02T10:00:00Z"),
            )
        harness.cache.upsert(
            PreferenceCacheEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(6, 0),
                java.time.LocalTime.of(8, 0),
                true,
            ),
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:01:00Z"))

        assertEquals(0, harness.lookup.lookups)
        assertTrue(harness.sender.keys.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.FAILED, entry.status)
        assertEquals("retry window elapsed", entry.errorMessage)
        assertEquals(null, entry.nextAttemptAt)
    }

    @Test
    fun aLaterRowDoesNotLookUpAfterItsRetryWindowCloses() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T10:59:00Z"),
            ).copy(
                attemptCount = 1,
                firstAttemptAt = Instant.parse("2026-06-02T10:00:00Z"),
                retryBudgetStartedAt = Instant.parse("2026-06-02T10:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T10:59:00Z"), clock = { Instant.parse("2026-06-02T11:01:00Z") })

        assertEquals(0, harness.lookup.lookups)
        assertTrue(harness.sender.keys.isEmpty())
        assertEquals(
            DeliveryStatus.FAILED,
            harness.logs.entries
                .single()
                .status,
        )
        assertEquals(
            "retry window elapsed",
            harness.logs.entries
                .single()
                .errorMessage,
        )
    }

    @Test
    fun quietHoursWaitingDoesNotConsumeTheRetryBudget() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        val userId = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )
        harness.cache.upsert(
            PreferenceCacheEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(6, 0),
                java.time.LocalTime.of(9, 0),
                true,
            ),
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val waiting = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, waiting.status)
        assertEquals(Instant.parse("2026-06-02T13:00:00Z"), waiting.nextAttemptAt)
        assertEquals(null, waiting.retryBudgetStartedAt)
        assertTrue(harness.sender.keys.isEmpty())

        harness.deferred.execute(now = Instant.parse("2026-06-02T13:00:00Z"))

        assertEquals(1, harness.sender.keys.size)
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(1, entry.attemptCount)
        assertEquals(Instant.parse("2026-06-02T13:01:00Z"), entry.nextAttemptAt)
        assertEquals(Instant.parse("2026-06-02T13:00:00Z"), entry.retryBudgetStartedAt)
    }

    @Test
    fun quietHoursDeferralRestartsTheRetryBudget() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        val userId = UUID.randomUUID()
        val providerKey = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                providerKey,
                nextAttemptAt = Instant.parse("2026-06-03T02:00:00Z"),
            ).copy(
                attemptCount = 1,
                firstAttemptAt = Instant.parse("2026-06-03T01:59:00Z"),
                retryBudgetStartedAt = Instant.parse("2026-06-03T01:59:00Z"),
            )
        harness.cache.upsert(
            PreferenceCacheEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )

        harness.deferred.execute(now = Instant.parse("2026-06-03T02:00:00Z"))

        val waiting = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, waiting.status)
        assertEquals(Instant.parse("2026-06-03T11:00:00Z"), waiting.nextAttemptAt)
        assertEquals(null, waiting.retryBudgetStartedAt)
        assertEquals(Instant.parse("2026-06-03T01:59:00Z"), waiting.firstAttemptAt)
        assertEquals(1, waiting.attemptCount)
        assertTrue(harness.sender.keys.isEmpty())

        harness.deferred.execute(now = Instant.parse("2026-06-03T11:00:00Z"))

        assertEquals(listOf(providerKey), harness.sender.keys)
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(2, entry.attemptCount)
        assertEquals(Instant.parse("2026-06-03T11:02:00Z"), entry.nextAttemptAt)
        assertEquals(Instant.parse("2026-06-03T11:00:00Z"), entry.retryBudgetStartedAt)
    }

    @Test
    fun reminderThatBecomesStaleBeforeTheProviderCallIsNotSent() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T10:59:00Z"),
                relevantUntil = Instant.parse("2026-06-02T11:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T10:59:00Z"), clock = { Instant.parse("2026-06-02T11:00:30Z") })

        assertTrue(harness.sender.keys.isEmpty())
        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun backoffStartsWhenTheFailureIsRecorded() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            )

        harness.deferred.execute(
            now = Instant.parse("2026-06-02T11:00:00Z"),
            clock = {
                if (harness.sender.keys.isEmpty()) {
                    Instant.parse("2026-06-02T11:00:00Z")
                } else {
                    Instant.parse("2026-06-02T11:03:00Z")
                }
            },
        )

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T11:04:00Z"), entry.nextAttemptAt)
        assertEquals(1, entry.attemptCount)
        assertEquals(Instant.parse("2026-06-02T11:00:00Z"), entry.firstAttemptAt)
    }

    @Test
    fun secondTemporaryFailureWaitsTwoMinutes() {
        val harness = harness(SendResult(false, null, "provider down", retryable = true))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                attemptCount = 1,
                firstAttemptAt = Instant.parse("2026-06-02T10:00:00Z"),
                retryBudgetStartedAt = Instant.parse("2026-06-02T10:00:00Z"),
            )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.DEFERRED, entry.status)
        assertEquals(Instant.parse("2026-06-02T11:02:00Z"), entry.nextAttemptAt)
        assertEquals(2, entry.attemptCount)
        assertEquals(Instant.parse("2026-06-02T10:00:00Z"), entry.firstAttemptAt)
        assertTrue(harness.published.isEmpty())
    }

    private fun deferredEntry(
        userId: UUID,
        eventType: NotificationEventType,
        providerKey: UUID,
        nextAttemptAt: Instant,
        templateValues: Map<String, String> = emptyMap(),
        relevantUntil: Instant? = null,
    ) = NotificationLogEntry(
        id = UUID.randomUUID(),
        userId = userId,
        sourceEventId = UUID.randomUUID(),
        eventType = eventType,
        channel = NotificationChannel.EMAIL,
        status = DeliveryStatus.DEFERRED,
        providerMessageId = null,
        sentAt = Instant.parse("2026-06-02T03:00:00Z"),
        errorMessage = null,
        providerKey = providerKey,
        claimedAt = Instant.parse("2026-06-02T03:00:00Z"),
        nextAttemptAt = nextAttemptAt,
        templateValues = templateValues,
        relevantUntil = relevantUntil,
    )

    @Test
    fun deferredAppointmentReminderExpiresWhenTheAppointmentMoves() {
        val harness = harness(SendResult(true, "provider-1", null))
        val appointmentId = UUID.randomUUID()
        val oldStart = Instant.parse("2026-06-02T14:00:00Z")
        val superseded =
            deferredEntry(UUID.randomUUID(), NotificationEventType.APPOINTMENT_REMINDER, UUID.randomUUID(), oldStart)
                .copy(appointmentId = appointmentId, relevantUntil = oldStart)
        val otherAppointment =
            deferredEntry(UUID.randomUUID(), NotificationEventType.APPOINTMENT_REMINDER, UUID.randomUUID(), oldStart)
                .copy(appointmentId = UUID.randomUUID(), relevantUntil = oldStart)
        harness.logs.entries += listOf(superseded, otherAppointment)

        harness.process.expireDeferredAppointmentReminder(
            appointmentId,
            oldStart,
            Instant.parse("2026-06-02T13:00:00Z"),
            superseded.sourceEventId,
        )

        val byId = harness.logs.entries.associateBy { it.id }
        assertEquals(DeliveryStatus.EXPIRED, byId[superseded.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[otherAppointment.id]?.status)
    }

    @Test
    fun reminderProcessedAfterItsAppointmentMovedExpiresWithoutSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        harness.process.expireDeferredAppointmentReminder(
            appointmentId,
            start,
            Instant.parse("2026-06-02T12:00:00Z"),
            harness.sourceEventId,
        )
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.APPOINTMENT_REMINDER,
            listOf(recipient),
            relevantUntil = start,
            appointmentId = appointmentId,
            sourceOccurredAt = Instant.parse("2026-06-02T11:00:00Z"),
            now = Instant.parse("2026-06-02T12:30:00Z"),
        )

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertEquals(
            Instant.parse("2026-06-02T11:00:00Z"),
            harness.logs.entries
                .single()
                .sourceOccurredAt,
        )
    }

    @Test
    fun deferredReminderForAMovedAppointmentExpiresInsteadOfSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )
        harness.logs.entries += deferred
        harness.logs.recordAppointmentReminderSupersession(
            appointmentId,
            start,
            Instant.parse("2026-06-02T11:30:00Z"),
            deferred.sourceEventId,
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun deferredTestReminderExpiresWhenTheTestMoves() {
        val harness = harness(SendResult(true, "provider-1", null))
        val testId = UUID.randomUUID()
        val oldStart = Instant.parse("2026-06-02T14:00:00Z")
        val superseded =
            deferredEntry(UUID.randomUUID(), NotificationEventType.TEST_REMINDER, UUID.randomUUID(), oldStart)
                .copy(testId = testId, relevantUntil = oldStart)
        val otherTest =
            deferredEntry(UUID.randomUUID(), NotificationEventType.TEST_REMINDER, UUID.randomUUID(), oldStart)
                .copy(testId = UUID.randomUUID(), relevantUntil = oldStart)
        harness.logs.entries += listOf(superseded, otherTest)

        harness.process.expireDeferredTestReminder(
            testId,
            oldStart,
            Instant.parse("2026-06-02T13:00:00Z"),
            superseded.sourceEventId,
        )

        val byId = harness.logs.entries.associateBy { it.id }
        assertEquals(DeliveryStatus.EXPIRED, byId[superseded.id]?.status)
        assertEquals(DeliveryStatus.DEFERRED, byId[otherTest.id]?.status)
    }

    @Test
    fun testReminderProcessedAfterItsTestMovedExpiresWithoutSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        val testId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        harness.process.expireDeferredTestReminder(
            testId,
            start,
            Instant.parse("2026-06-02T12:00:00Z"),
            harness.sourceEventId,
        )
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_REMINDER,
            listOf(recipient),
            relevantUntil = start,
            testId = testId,
            sourceOccurredAt = Instant.parse("2026-06-02T11:00:00Z"),
            now = Instant.parse("2026-06-02T12:30:00Z"),
        )

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertEquals(
            testId,
            harness.logs.entries
                .single()
                .testId,
        )
    }

    @Test
    fun deferredReminderForAMovedTestExpiresInsteadOfSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                "Test",
                "Hi {{recipient}}",
            ),
        )
        val testId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                testId = testId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )
        harness.logs.entries += deferred
        harness.logs.recordTestReminderSupersession(
            testId,
            start,
            Instant.parse("2026-06-02T11:30:00Z"),
            deferred.sourceEventId,
        )

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun deferredReminderIssuedAfterTheAppointmentMovedBackStillSends() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T12:00:00Z"),
            )
        harness.logs.entries += deferred
        // The A -> B move at 11:30 predates this reminder, issued for the moved-back-to A start.
        harness.logs.recordAppointmentReminderSupersession(appointmentId, start, Instant.parse("2026-06-02T11:30:00Z"), null)

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single()
                .status,
        )
    }

    @Test
    fun deferredReminderSupersededByEventIdExpiresEvenWhenItsClockRunsAhead() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val supersededEventId = UUID.randomUUID()
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                sourceEventId = supersededEventId,
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T12:00:00Z"),
            )
        harness.logs.entries += deferred
        // The move's timestamp (11:30) predates the reminder's (12:00) only because the
        // producing replicas' clocks disagree; the event id still identifies it.
        harness.logs.recordAppointmentReminderSupersession(appointmentId, start, Instant.parse("2026-06-02T11:30:00Z"), supersededEventId)

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun deferredReminderFromAMovedBackAppointmentStillSendsWhenItsClockRunsBehind() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )
        harness.logs.entries += deferred
        // A replayed A -> B move naming the original A reminder; this reminder is the new A one.
        harness.logs.recordAppointmentReminderSupersession(appointmentId, start, Instant.parse("2026-06-02T11:30:00Z"), UUID.randomUUID())

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single()
                .status,
        )
    }

    @Test
    fun reminderWhoseAppointmentMovesDuringLookupExpiresInsteadOfSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T16:00:00Z")
        harness.lookup.onLookup = {
            harness.logs.recordAppointmentReminderSupersession(
                appointmentId,
                start,
                Instant.parse("2026-06-02T12:00:00Z"),
                harness.sourceEventId,
            )
        }
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.APPOINTMENT_REMINDER,
            listOf(recipient),
            relevantUntil = start,
            appointmentId = appointmentId,
            sourceOccurredAt = Instant.parse("2026-06-02T11:00:00Z"),
            now = Instant.parse("2026-06-02T10:00:00Z"),
        )

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun deferredReminderWhoseAppointmentMovesDuringLookupExpiresInsteadOfSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                "Lesson",
                "Hi {{recipient}}",
            ),
        )
        val appointmentId = UUID.randomUUID()
        val start = Instant.parse("2026-06-02T14:00:00Z")
        val deferred =
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_REMINDER,
                UUID.randomUUID(),
                Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(
                appointmentId = appointmentId,
                relevantUntil = start,
                sourceOccurredAt = Instant.parse("2026-06-02T10:00:00Z"),
            )
        harness.logs.entries += deferred
        harness.lookup.onLookup = {
            harness.logs.recordAppointmentReminderSupersession(
                appointmentId,
                start,
                Instant.parse("2026-06-02T11:30:00Z"),
                deferred.sourceEventId,
            )
        }

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun appointmentRemindersAreLoggedAgainstTheirAppointment() {
        val harness = harness(SendResult(true, "provider-1", null))
        val appointmentId = UUID.randomUUID()
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.APPOINTMENT_REMINDER,
            listOf(recipient),
            relevantUntil = Instant.parse("2026-06-02T16:00:00Z"),
            appointmentId = appointmentId,
            now = Instant.parse("2026-06-02T10:00:00Z"),
        )

        assertEquals(
            appointmentId,
            harness.logs.entries
                .single()
                .appointmentId,
        )
    }

    @Test
    fun staleReminderArrivingOutsideQuietHoursExpiresWithoutSending() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_REMINDER,
            listOf(recipient),
            relevantUntil = Instant.parse("2026-06-02T10:00:00Z"),
            now = Instant.parse("2026-06-02T16:00:00Z"),
        )

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun staleReminderInsideQuietHoursExpiresInsteadOfDeferring() {
        val harness = harness(SendResult(true, "provider-1", null))
        val recipient = Recipient(UUID.randomUUID(), "student@example.com")
        harness.cache.upsert(
            PreferenceCacheEntry(
                recipient.userId,
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                true,
                1,
                java.time.LocalTime.of(22, 0),
                java.time.LocalTime.of(7, 0),
                true,
            ),
        )

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_REMINDER,
            listOf(recipient),
            relevantUntil = Instant.parse("2026-06-02T02:00:00Z"),
            now = Instant.parse("2026-06-02T03:00:00Z"),
        )

        assertEquals(
            DeliveryStatus.EXPIRED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun redeliveryLeavesAScheduledRetryClaimToTheDeferredWorker() {
        val harness = harness(SendResult(true, "provider-9", null))
        val userId = UUID.randomUUID()
        val providerKey = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                providerKey,
                nextAttemptAt = Instant.parse("2026-06-02T15:01:00Z"),
            ).copy(
                status = DeliveryStatus.CLAIMED,
                sourceEventId = harness.sourceEventId,
                claimedAt = Instant.parse("2026-06-02T15:01:00Z"),
            )

        harness.process.execute(
            harness.sourceEventId,
            NotificationEventType.TEST_SCHEDULED,
            listOf(Recipient(userId, "student@example.com")),
            now = Instant.parse("2026-06-02T14:00:00Z"),
        )

        assertTrue(harness.sender.keys.isEmpty())
        val entry = harness.logs.entries.single()
        assertEquals(DeliveryStatus.CLAIMED, entry.status)
        assertEquals(Instant.parse("2026-06-02T15:01:00Z"), entry.nextAttemptAt)
        assertEquals(providerKey, entry.providerKey)
    }

    @Test
    fun abandonedDeferredClaimIsRecoveredAndSent() {
        val harness = harness(SendResult(true, "provider-9", null))
        val userId = UUID.randomUUID()
        val providerKey = UUID.randomUUID()
        harness.logs.entries +=
            deferredEntry(
                userId,
                NotificationEventType.TEST_SCHEDULED,
                providerKey,
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(status = DeliveryStatus.CLAIMED, claimedAt = Instant.parse("2026-06-02T10:30:00Z"))

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.SENT,
            harness.logs.entries
                .single()
                .status,
        )
        assertEquals(listOf(providerKey), harness.sender.keys)
    }

    @Test
    fun freshlyClaimedDeferredRowIsNotPickedUpAgain() {
        val harness = harness(SendResult(true, "provider-9", null))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(status = DeliveryStatus.CLAIMED, claimedAt = Instant.parse("2026-06-02T10:59:00Z"))

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.CLAIMED,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
    }

    @Test
    fun retriesPastTheDedupWindowBecomeUncertainWithoutSending() {
        val harness = harness(SendResult(true, "provider-9", null), Duration.ofMinutes(10))
        harness.logs.entries +=
            deferredEntry(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                UUID.randomUUID(),
                nextAttemptAt = Instant.parse("2026-06-02T11:00:00Z"),
            ).copy(firstAttemptAt = Instant.parse("2026-06-02T10:49:00Z"))

        harness.deferred.execute(now = Instant.parse("2026-06-02T11:00:00Z"))

        assertEquals(
            DeliveryStatus.UNCERTAIN,
            harness.logs.entries
                .single()
                .status,
        )
        assertTrue(harness.sender.channels.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun historyPassesFiltersThrough() {
        val repository = mockk<NotificationLogRepository>()
        val userId = UUID.randomUUID()
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        every { repository.history(any(), any(), any(), any()) } returns emptyList()

        GetNotificationHistoryUseCase(repository).execute(userId, NotificationEventType.PAYMENT_DUE, from, to)

        verify(exactly = 1) { repository.history(userId, NotificationEventType.PAYMENT_DUE, from, to) }
    }

    @Test
    fun templateSaveReturnsTheStoredSubjectAndBody() {
        val repository = InMemoryTemplates()
        val saved =
            UpdateTemplateUseCase(repository).execute(
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                "Upcoming test",
                "Hi {{recipient}}",
            )

        assertEquals("Upcoming test", saved.subjectTemplate)
        assertEquals("Hi {{recipient}}", saved.bodyTemplate)
        assertEquals(saved, repository.find(NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL))
    }

    private fun harness(
        result: SendResult,
        dedupWindow: Duration = Duration.ofHours(24),
    ): Harness {
        val logs = InMemoryNotificationLog()
        val cache = InMemoryPreferenceCache()
        val templates = InMemoryTemplates()
        templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.TEST_SCHEDULED,
                NotificationChannel.EMAIL,
                "Test",
                "Hi {{recipient}}",
            ),
        )
        templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.PAYMENT_DUE,
                NotificationChannel.EMAIL,
                "Due",
                "Hi {{recipient}}",
            ),
        )
        templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.PAYMENT_OVERDUE,
                NotificationChannel.EMAIL,
                "Overdue",
                "Hi {{recipient}}",
            ),
        )
        templates.save(
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.APPOINTMENT_CREATED,
                NotificationChannel.EMAIL,
                "Booked",
                "Hi {{recipient}}",
            ),
        )
        val sender = RecordingSender(result)
        val publisher = mockk<DomainEventPublisher>()
        val published = mutableListOf<EventEnvelope<*>>()
        val lookup = ScriptedEmailLookup()
        every { publisher.publish(capture(published)) } just runs
        return Harness(
            ProcessDomainEventUseCase(
                cache,
                templates,
                logs,
                sender,
                publisher,
                lookup,
                dedupWindow,
                ZoneId.of("America/New_York"),
            ),
            ProcessDeferredDeliveriesUseCase(
                cache,
                templates,
                logs,
                sender,
                publisher,
                lookup,
                dedupWindow,
                ZoneId.of("America/New_York"),
            ),
            logs,
            cache,
            templates,
            sender,
            published,
            lookup,
            UUID.randomUUID(),
        )
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        val useCases =
            listOf(
                ProcessDomainEventUseCase::class.java,
                ProcessDeferredDeliveriesUseCase::class.java,
                UpdatePreferenceCacheUseCase::class.java,
                GetNotificationHistoryUseCase::class.java,
                UpdateTemplateUseCase::class.java,
                ListTemplatesUseCase::class.java,
            )
        val annotations =
            useCases.flatMap { useCase ->
                val constructors =
                    useCase.declaredConstructors.flatMap {
                        it.declaredAnnotations.toList() +
                            it.parameterAnnotations.flatten()
                    }
                val methods = useCase.declaredMethods.flatMap { it.declaredAnnotations.toList() + it.parameterAnnotations.flatten() }
                (useCase.declaredAnnotations.toList() + constructors + methods)
                    .map { "${useCase.simpleName} @${it.annotationClass.java.name}" }
            }
        val frameworkAnnotations =
            annotations.filter {
                listOf(" @jakarta.", " @io.quarkus.", " @org.eclipse.microprofile.").any(it::contains)
            }

        assertTrue(frameworkAnnotations.isEmpty(), "framework annotations found: $frameworkAnnotations")
    }

    private data class Harness(
        val process: ProcessDomainEventUseCase,
        val deferred: ProcessDeferredDeliveriesUseCase,
        val logs: InMemoryNotificationLog,
        val cache: InMemoryPreferenceCache,
        val templates: InMemoryTemplates,
        val sender: RecordingSender,
        val published: MutableList<EventEnvelope<*>>,
        val lookup: ScriptedEmailLookup,
        val sourceEventId: UUID,
    )
}

private class ScriptedEmailLookup : RecipientEmailLookup {
    var result: EmailLookup = EmailLookup.Found("student@example.com")
    val byUser = mutableMapOf<UUID, EmailLookup>()
    var lookups = 0
    var onLookup: () -> Unit = {}

    override fun lookup(userId: UUID): EmailLookup {
        lookups++
        onLookup()
        return byUser[userId] ?: result
    }
}

private fun templatesForRecovery(): InMemoryTemplates {
    val templates = InMemoryTemplates()
    templates.save(
        NotificationTemplate(
            UUID.randomUUID(),
            NotificationEventType.TEST_SCHEDULED,
            NotificationChannel.EMAIL,
            "Test",
            "Hi {{recipient}}",
        ),
    )
    return templates
}

private class AcceptOnceSender : NotificationSender {
    val attempts = mutableListOf<UUID>()
    val accepted = mutableSetOf<UUID>()
    var crashAfterAccept = true

    override fun send(
        channel: NotificationChannel,
        recipient: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult {
        attempts += providerKey
        if (providerKey in accepted) return SendResult(true, "provider-1", null)
        accepted += providerKey
        if (crashAfterAccept) throw IllegalStateException("crash after acceptance")
        return SendResult(true, "provider-1", null)
    }
}

private class RecordingSender(
    private val result: SendResult,
) : NotificationSender {
    val channels = mutableListOf<NotificationChannel>()
    val bodies = mutableListOf<String>()
    val addresses = mutableListOf<String>()
    val keys = mutableListOf<UUID>()

    override fun send(
        channel: NotificationChannel,
        recipient: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult {
        channels += channel
        bodies += body
        addresses += recipient
        keys += providerKey
        return result
    }
}

private class InMemoryNotificationLog : NotificationLogRepository {
    val entries = mutableListOf<NotificationLogEntry>()

    override fun existsFor(
        sourceEventId: UUID,
        userId: UUID,
        channel: NotificationChannel,
    ) = entries.any { it.sourceEventId == sourceEventId && it.userId == userId && it.channel == channel }

    override fun save(entry: NotificationLogEntry): NotificationLogEntry {
        entries += entry
        return entry
    }

    val supersessions = mutableListOf<Supersession>()

    data class Supersession(
        val appointmentId: UUID,
        val scheduledStart: Instant,
        val supersededAt: Instant,
        val reminderEventId: UUID?,
    )

    override fun expireDeferredAppointmentReminders(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ): Int =
        synchronized(entries) {
            var expired = 0
            for (index in entries.indices) {
                val row = entries[index]
                val identified = supersededReminderEventId != null && row.sourceEventId == supersededReminderEventId
                if (
                    row.eventType == NotificationEventType.APPOINTMENT_REMINDER &&
                    row.appointmentId == appointmentId &&
                    row.relevantUntil == scheduledStart &&
                    identified &&
                    (row.status == DeliveryStatus.DEFERRED || row.status == DeliveryStatus.CLAIMED)
                ) {
                    entries[index] = row.copy(status = DeliveryStatus.EXPIRED)
                    expired++
                }
            }
            expired
        }

    override fun recordAppointmentReminderSupersession(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) {
        synchronized(supersessions) {
            supersessions += Supersession(appointmentId, scheduledStart, supersededAt, supersededReminderEventId)
        }
    }

    override fun isAppointmentReminderSuperseded(
        appointmentId: UUID,
        scheduledStart: Instant,
        reminderOccurredAt: Instant,
        reminderEventId: UUID,
    ): Boolean =
        synchronized(supersessions) {
            supersessions.any { supersession ->
                supersession.appointmentId == appointmentId &&
                    supersession.scheduledStart == scheduledStart &&
                    supersession.reminderEventId != null &&
                    supersession.reminderEventId == reminderEventId
            }
        }

    val testSupersessions = mutableListOf<TestSupersession>()

    data class TestSupersession(
        val testId: UUID,
        val scheduledStart: Instant,
        val supersededAt: Instant,
        val reminderEventId: UUID?,
    )

    override fun expireDeferredTestReminders(
        testId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ): Int =
        synchronized(entries) {
            var expired = 0
            for (index in entries.indices) {
                val row = entries[index]
                val identified = supersededReminderEventId != null && row.sourceEventId == supersededReminderEventId
                if (
                    row.eventType == NotificationEventType.TEST_REMINDER &&
                    row.testId == testId &&
                    row.relevantUntil == scheduledStart &&
                    identified &&
                    (row.status == DeliveryStatus.DEFERRED || row.status == DeliveryStatus.CLAIMED)
                ) {
                    entries[index] = row.copy(status = DeliveryStatus.EXPIRED)
                    expired++
                }
            }
            expired
        }

    override fun recordTestReminderSupersession(
        testId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) {
        synchronized(testSupersessions) {
            testSupersessions += TestSupersession(testId, scheduledStart, supersededAt, supersededReminderEventId)
        }
    }

    override fun isTestReminderSuperseded(
        testId: UUID,
        scheduledStart: Instant,
        reminderOccurredAt: Instant,
        reminderEventId: UUID,
    ): Boolean =
        synchronized(testSupersessions) {
            testSupersessions.any { supersession ->
                supersession.testId == testId &&
                    supersession.scheduledStart == scheduledStart &&
                    supersession.reminderEventId != null &&
                    supersession.reminderEventId == reminderEventId
            }
        }

    override fun beginClaim(
        draft: NotificationLogEntry,
        now: Instant,
    ): DeliveryClaim =
        synchronized(entries) {
            val existing =
                entries.indexOfFirst {
                    it.sourceEventId == draft.sourceEventId && it.userId == draft.userId &&
                        it.channel == draft.channel
                }
            if (existing < 0) {
                val stored = draft.copy(status = DeliveryStatus.CLAIMED, claimedAt = now, sentAt = now)
                entries += stored
                return DeliveryClaim.Ready(stored)
            }
            val row = entries[existing]
            if (row.status != DeliveryStatus.CLAIMED || row.nextAttemptAt != null) return DeliveryClaim.Skip
            DeliveryClaim.Ready(row)
        }

    override fun withOwnedClaim(
        id: UUID,
        now: Instant,
        dedupWindow: Duration,
        action: (NotificationLogEntry) -> ClaimOutcome,
    ): ClaimOutcome? =
        synchronized(entries) {
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) return null
            val row = entries[index]
            if (row.status != DeliveryStatus.CLAIMED) return null
            if (now.isAfter((row.firstAttemptAt ?: row.claimedAt).plus(dedupWindow))) {
                entries[index] =
                    row.copy(status = DeliveryStatus.UNCERTAIN, errorMessage = "acceptance unknown after deduplication window")
                return null
            }
            val outcome = action(row)
            entries[index] =
                row.copy(
                    status = outcome.status,
                    providerMessageId = outcome.providerMessageId,
                    errorMessage = outcome.errorMessage,
                    nextAttemptAt = outcome.nextAttemptAt,
                    templateValues = outcome.templateValues,
                    relevantUntil = outcome.relevantUntil,
                    attemptCount = outcome.attemptCount ?: row.attemptCount,
                    firstAttemptAt = outcome.firstAttemptAt ?: row.firstAttemptAt,
                    retryBudgetStartedAt =
                        if (outcome.updateRetryBudget) outcome.retryBudgetStartedAt else row.retryBudgetStartedAt,
                )
            outcome
        }

    override fun dueDeferred(
        now: Instant,
        limit: Int,
        staleBefore: Instant,
    ) = synchronized(entries) {
        entries
            .filter { entry ->
                entry.nextAttemptAt != null && !entry.nextAttemptAt.isAfter(now) &&
                    (
                        entry.status == DeliveryStatus.DEFERRED ||
                            (entry.status == DeliveryStatus.CLAIMED && !entry.claimedAt.isAfter(staleBefore))
                    )
            }.sortedBy { it.nextAttemptAt }
            .take(limit)
    }

    override fun claimDeferred(
        id: UUID,
        now: Instant,
        staleBefore: Instant,
    ): NotificationLogEntry? =
        synchronized(entries) {
            val index = entries.indexOfFirst { it.id == id }
            if (index < 0) return null
            val row = entries[index]
            val claimable =
                row.nextAttemptAt != null && !row.nextAttemptAt.isAfter(now) &&
                    (
                        row.status == DeliveryStatus.DEFERRED ||
                            (row.status == DeliveryStatus.CLAIMED && !row.claimedAt.isAfter(staleBefore))
                    )
            if (!claimable) return null
            val claimed = row.copy(status = DeliveryStatus.CLAIMED, claimedAt = now, firstAttemptAt = row.firstAttemptAt ?: now)
            entries[index] = claimed
            claimed
        }

    override fun history(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ) = entries
}

private class InMemoryPreferenceCache : PreferenceCacheRepository {
    val disabled = mutableSetOf<Triple<UUID, NotificationEventType, NotificationChannel>>()
    private val entries = mutableMapOf<Triple<UUID, NotificationEventType, NotificationChannel>, PreferenceCacheEntry>()

    override fun isEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = Triple(userId, eventType, channel) !in disabled

    override fun upsert(entry: PreferenceCacheEntry): Boolean {
        val key = Triple(entry.userId, entry.eventType, entry.channel)
        val cached = entries[key]
        if (cached != null && entry.quietHoursSpecified && entry.revision < cached.revision) return false
        if (cached != null && !entry.quietHoursSpecified && entry.revision <= cached.revision &&
            !(entry.revision == 0L && cached.revision == 0L)
        ) {
            return false
        }
        val kept =
            if (entry.quietHoursSpecified || cached == null) {
                entry
            } else {
                entry.copy(quietHoursStart = cached.quietHoursStart, quietHoursEnd = cached.quietHoursEnd)
            }
        entries[key] = kept
        if (entry.enabled) disabled.remove(key) else disabled.add(key)
        return true
    }

    override fun find(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): PreferenceCacheEntry? {
        val key = Triple(userId, eventType, channel)
        return entries[key] ?: if (key in disabled) PreferenceCacheEntry(userId, eventType, channel, false) else null
    }
}

private class InMemoryTemplates : TemplateRepository {
    val rows = linkedMapOf<Pair<NotificationEventType, NotificationChannel>, NotificationTemplate>()

    override fun find(
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = rows[eventType to channel]

    override fun save(template: NotificationTemplate): NotificationTemplate {
        val existing = rows[template.eventType to template.channel]
        val stored = existing?.copy(subjectTemplate = template.subjectTemplate, bodyTemplate = template.bodyTemplate) ?: template
        rows[template.eventType to template.channel] = stored
        return stored
    }

    override fun list() = rows.values.toList()
}
