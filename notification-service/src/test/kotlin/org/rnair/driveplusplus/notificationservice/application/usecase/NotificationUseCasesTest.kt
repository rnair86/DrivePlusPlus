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
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import java.time.Instant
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
    fun missingTemplateStoresNothing() {
        val harness = harness(SendResult(true, "provider-1", null))
        harness.templates.rows.clear()

        harness.process.execute(harness.sourceEventId, NotificationEventType.TEST_SCHEDULED, listOf(Recipient(UUID.randomUUID(), "a")))

        assertTrue(harness.logs.entries.isEmpty())
        assertTrue(harness.published.isEmpty())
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
    fun unavailableLookupIsRetryableAndStoresNothing() {
        val harness = harness(SendResult(true, "provider-1", null))
        val userId = UUID.randomUUID()
        harness.lookup.byUser[userId] = EmailLookup.Unavailable

        assertThrows<RecipientLookupUnavailable> {
            harness.process.execute(
                harness.sourceEventId,
                NotificationEventType.TEST_SCHEDULED,
                listOf(Recipient(userId, "student@example.com")),
            )
        }

        assertTrue(harness.sender.addresses.isEmpty())
        assertTrue(harness.logs.entries.isEmpty())
        assertTrue(harness.published.isEmpty())
    }

    @Test
    fun unavailableLookupForALaterRecipientDoesNotSendTheEarlierOne() {
        val harness = harness(SendResult(true, "provider-1", null))
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        harness.lookup.byUser[first] = EmailLookup.Found("first@example.com")
        harness.lookup.byUser[second] = EmailLookup.Unavailable

        assertThrows<RecipientLookupUnavailable> {
            harness.process.execute(
                harness.sourceEventId,
                NotificationEventType.APPOINTMENT_CREATED,
                listOf(Recipient(first, ""), Recipient(second, "")),
            )
        }

        assertTrue(harness.sender.addresses.isEmpty())
        assertTrue(harness.logs.entries.isEmpty())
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
    fun cacheUpsertChangesIsEnabled() {
        val cache = InMemoryPreferenceCache()
        val userId = UUID.randomUUID()

        assertTrue(cache.isEnabled(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))
        UpdatePreferenceCacheUseCase(cache).execute(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, false, 1)

        assertFalse(cache.isEnabled(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL))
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

    private fun harness(result: SendResult): Harness {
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
            ProcessDomainEventUseCase(cache, templates, logs, sender, publisher, lookup),
            logs,
            cache,
            templates,
            sender,
            published,
            lookup,
            UUID.randomUUID(),
        )
    }

    private data class Harness(
        val process: ProcessDomainEventUseCase,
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

    override fun lookup(userId: UUID) = byUser[userId] ?: result
}

private class RecordingSender(
    private val result: SendResult,
) : NotificationSender {
    val channels = mutableListOf<NotificationChannel>()
    val bodies = mutableListOf<String>()
    val addresses = mutableListOf<String>()

    override fun send(
        channel: NotificationChannel,
        recipient: String,
        subject: String?,
        body: String,
    ): SendResult {
        channels += channel
        bodies += body
        addresses += recipient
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

    override fun history(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ) = entries
}

private class InMemoryPreferenceCache : PreferenceCacheRepository {
    val disabled = mutableSetOf<Triple<UUID, NotificationEventType, NotificationChannel>>()
    private val revisions = mutableMapOf<Triple<UUID, NotificationEventType, NotificationChannel>, Long>()

    override fun isEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = Triple(userId, eventType, channel) !in disabled

    override fun upsert(entry: PreferenceCacheEntry): Boolean {
        val key = Triple(entry.userId, entry.eventType, entry.channel)
        val cached = revisions[key]
        if (cached != null && entry.revision <= cached && !(entry.revision == 0L && cached == 0L)) return false
        revisions[key] = entry.revision
        if (entry.enabled) disabled.remove(key) else disabled.add(key)
        return true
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
