package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDomainEventUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdatePreferenceCacheUseCase
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class NotificationListenerTest {
    @Test
    fun forwardsAMappedDomainEvent() {
        val process = mockk<ProcessDomainEventUseCase>()
        val eventId = UUID.fromString("00000000-0000-0000-0000-00000000d101")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d102")
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("studentId", studentId.toString())
                .put("email", "student@example.com")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(domainEnvelope(eventId, "user.student.registered", payload))

        verify(exactly = 1) {
            process.execute(
                eventId,
                NotificationEventType.STUDENT_REGISTERED,
                listOf(Recipient(studentId, "")),
                emptyMap(),
                null,
                null,
                null,
                Instant.parse("2026-10-22T12:00:00Z"),
                any(),
            )
        }
    }

    @Test
    fun ignoresAnUnmappedDomainEvent() {
        val process = mockk<ProcessDomainEventUseCase>()
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.randomUUID(), "class.session.scheduled", JsonNodeFactory.instance.objectNode()),
        )

        verify(exactly = 0) { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun forwardsAClassSessionToEachRecordedRecipientOnce() {
        val process = mockk<ProcessDomainEventUseCase>()
        val eventId = UUID.fromString("00000000-0000-0000-0000-00000000d111")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d112")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d113")
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance.objectNode().apply {
                putArray("recipientIds").add(studentId.toString()).add(instructorId.toString()).add(studentId.toString())
                put("oldDate", "2026-11-03")
                put("newDate", "2026-11-10")
                put("oldStartTime", "09:00")
                put("newStartTime", "13:00")
                put("oldEndTime", "11:00")
                put("newEndTime", "15:00")
            }

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(domainEnvelope(eventId, "class.session.rescheduled", payload))

        verify(exactly = 1) {
            process.execute(
                eventId,
                NotificationEventType.CLASS_SESSION_RESCHEDULED,
                listOf(Recipient(studentId, ""), Recipient(instructorId, "")),
                mapOf(
                    "oldDate" to "2026-11-03",
                    "newDate" to "2026-11-10",
                    "oldStartTime" to "09:00",
                    "newStartTime" to "13:00",
                    "oldEndTime" to "11:00",
                    "newEndTime" to "15:00",
                ),
                Instant.parse("2026-11-10T18:00:00Z"),
                null,
                null,
                Instant.parse("2026-10-22T12:00:00Z"),
                any(),
            )
        }
    }

    @Test
    fun dispatchReturnsWhenTheUseCaseFinishesAScheduledRetry() {
        val process = mockk<ProcessDomainEventUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d121")
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("studentId", studentId.toString())
                .put("email", "student@example.com")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.fromString("00000000-0000-0000-0000-00000000d120"), "user.student.registered", payload),
        )
    }

    @Test
    fun dispatchPropagatesACrashSoTheBrokerCanRedeliver() {
        val process = mockk<ProcessDomainEventUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d131")
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            IllegalStateException("crash after acceptance")
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("studentId", studentId.toString())
                .put("email", "student@example.com")

        assertThrows<IllegalStateException> {
            DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
                domainEnvelope(UUID.fromString("00000000-0000-0000-0000-00000000d130"), "user.student.registered", payload),
            )
        }
    }

    @Test
    fun forwardsPreferenceUpdatesAndIgnoresUnknownNames() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000d103")
        every { update.execute(any(), any(), any(), any(), any(), any(), any(), any()) } returns true
        val listener = PreferenceUpdatedListener(update)

        listener.onMessage(preferenceEnvelope(userId, "APPOINTMENT_CREATED", "EMAIL", false))
        listener.onMessage(preferenceEnvelope(userId, "NOT_A_TYPE", "EMAIL", true))

        verify(exactly = 1) {
            update.execute(userId, NotificationEventType.APPOINTMENT_CREATED, NotificationChannel.EMAIL, false, 3, null, null, false)
        }
    }

    @Test
    fun forwardsTheAppointmentIdOfAReminder() {
        val process = mockk<ProcessDomainEventUseCase>()
        val eventId = UUID.randomUUID()
        val appointmentId = UUID.randomUUID()
        val studentId = UUID.randomUUID()
        val instructorId = UUID.randomUUID()
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("appointmentId", appointmentId.toString())
                .put("studentId", studentId.toString())
                .put("instructorId", instructorId.toString())
                .put("startAt", "2026-11-03T14:00:00Z")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(domainEnvelope(eventId, "appointment.reminder.due", payload))

        verify(exactly = 1) {
            process.execute(
                eventId,
                NotificationEventType.APPOINTMENT_REMINDER,
                listOf(Recipient(studentId, ""), Recipient(instructorId, "")),
                emptyMap(),
                Instant.parse("2026-11-03T14:00:00Z"),
                appointmentId,
                null,
                Instant.parse("2026-10-22T12:00:00Z"),
                any(),
            )
        }
    }

    @Test
    fun expiresDeferredRemindersWhenAnAppointmentIsRescheduled() {
        val process = mockk<ProcessDomainEventUseCase>()
        val appointmentId = UUID.randomUUID()
        val supersededReminderEventId = UUID.randomUUID()
        every {
            process.expireDeferredAppointmentReminder(
                appointmentId,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-10-22T12:00:00Z"),
                supersededReminderEventId,
            )
        } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("appointmentId", appointmentId.toString())
                .put("oldStart", "2026-11-03T14:00:00Z")
                .put("newStart", "2026-11-04T14:00:00Z")
                .put("supersededReminderEventId", supersededReminderEventId.toString())

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.randomUUID(), "appointment.rescheduled", payload),
        )

        verify(exactly = 1) {
            process.expireDeferredAppointmentReminder(
                appointmentId,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-10-22T12:00:00Z"),
                supersededReminderEventId,
            )
        }
    }

    @Test
    fun doesNotExpireDeferredRemindersWhenOnlyTheEndTimeChanges() {
        val process = mockk<ProcessDomainEventUseCase>()
        every { process.expireDeferredAppointmentReminder(any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("appointmentId", UUID.randomUUID().toString())
                .put("oldStart", "2026-11-03T14:00:00Z")
                .put("newStart", "2026-11-03T14:00:00Z")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.randomUUID(), "appointment.rescheduled", payload),
        )

        verify(exactly = 0) { process.expireDeferredAppointmentReminder(any(), any(), any(), any()) }
    }

    @Test
    fun forwardsTheTestIdOfAReminder() {
        val process = mockk<ProcessDomainEventUseCase>()
        val eventId = UUID.randomUUID()
        val testId = UUID.randomUUID()
        val studentId = UUID.randomUUID()
        every { process.execute(any(), any(), any(), any(), any(), any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("testId", testId.toString())
                .put("studentId", studentId.toString())
                .put("scheduledAt", "2026-11-03T14:00:00Z")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(domainEnvelope(eventId, "test.reminder.due", payload))

        verify(exactly = 1) {
            process.execute(
                eventId,
                NotificationEventType.TEST_REMINDER,
                listOf(Recipient(studentId, "")),
                emptyMap(),
                Instant.parse("2026-11-03T14:00:00Z"),
                null,
                testId,
                Instant.parse("2026-10-22T12:00:00Z"),
                any(),
            )
        }
    }

    @Test
    fun expiresDeferredRemindersWhenATestIsRescheduled() {
        val process = mockk<ProcessDomainEventUseCase>()
        val testId = UUID.randomUUID()
        val supersededReminderEventId = UUID.randomUUID()
        every {
            process.expireDeferredTestReminder(
                testId,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-10-22T12:00:00Z"),
                supersededReminderEventId,
            )
        } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("testId", testId.toString())
                .put("oldTime", "2026-11-03T14:00:00Z")
                .put("newTime", "2026-11-04T14:00:00Z")
                .put("supersededReminderEventId", supersededReminderEventId.toString())

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.randomUUID(), "test.rescheduled", payload),
        )

        verify(exactly = 1) {
            process.expireDeferredTestReminder(
                testId,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-10-22T12:00:00Z"),
                supersededReminderEventId,
            )
        }
    }

    @Test
    fun doesNotExpireDeferredTestRemindersForALegacyReschedule() {
        val process = mockk<ProcessDomainEventUseCase>()
        every { process.expireDeferredTestReminder(any(), any(), any(), any()) } just runs
        val payload =
            JsonNodeFactory.instance
                .objectNode()
                .put("testId", UUID.randomUUID().toString())
                .put("oldTime", "2026-11-03T14:00:00Z")
                .put("newTime", "2026-11-04T14:00:00Z")

        DomainEventListener(process, ZoneId.of("America/New_York")).dispatch(
            domainEnvelope(UUID.randomUUID(), "test.rescheduled", payload),
        )

        verify(exactly = 0) { process.expireDeferredTestReminder(any(), any(), any(), any()) }
    }

    private fun domainEnvelope(
        eventId: UUID,
        eventType: String,
        payload: com.fasterxml.jackson.databind.JsonNode,
    ) = DomainEventEnvelope(
        eventId = eventId,
        eventType = eventType,
        occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
        version = "1.0",
        source = "user-service",
        payload = payload,
    )

    private fun preferenceEnvelope(
        userId: UUID,
        eventType: String,
        channel: String,
        enabled: Boolean,
    ) = PreferenceUpdatedEnvelope(
        eventId = UUID.randomUUID(),
        eventType = "preference.updated",
        occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
        version = "1.0",
        source = "notification-preference-service",
        payload = PreferenceUpdatedPayload(userId, eventType, channel, enabled, 3),
    )
}
