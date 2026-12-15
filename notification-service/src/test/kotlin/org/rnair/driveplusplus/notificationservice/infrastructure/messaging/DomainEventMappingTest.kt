package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import java.time.Instant
import java.util.UUID

class DomainEventMappingTest {
    @Test
    fun mapsEachRoutedKey() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d001")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d002")

        assertEquals(
            NotificationEventType.STUDENT_REGISTERED to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("user.student.registered", payload("studentId" to studentId, "email" to "student@example.com")),
        )
        assertEquals(
            NotificationEventType.INSTRUCTOR_REGISTERED to listOf(Recipient(instructorId, "")),
            DomainEventMapping.map(
                "user.instructor.registered",
                payload("instructorId" to instructorId, "email" to "instructor@example.com"),
            ),
        )
        assertEquals(
            NotificationEventType.APPOINTMENT_CREATED to
                listOf(Recipient(studentId, ""), Recipient(instructorId, "")),
            DomainEventMapping.map("appointment.created", payload("studentId" to studentId, "instructorId" to instructorId)),
        )
        assertEquals(
            NotificationEventType.APPOINTMENT_REMINDER to
                listOf(Recipient(studentId, ""), Recipient(instructorId, "")),
            DomainEventMapping.map("appointment.reminder.due", payload("studentId" to studentId, "instructorId" to instructorId)),
        )
        assertEquals(
            NotificationEventType.APPOINTMENT_CANCELLED to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("appointment.cancelled", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.TEST_SCHEDULED to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("test.scheduled", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.TEST_REMINDER to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("test.reminder.due", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.TEST_RESULT_PUBLISHED to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("test.result.published", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.PAYMENT_DUE to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("payment.reminder.due", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.PAYMENT_OVERDUE to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("payment.overdue", payload("studentId" to studentId)),
        )
        assertEquals(
            NotificationEventType.PAYMENT_RECEIVED to listOf(Recipient(studentId, "")),
            DomainEventMapping.map("payment.received", payload("studentId" to studentId)),
        )
    }

    @Test
    fun unmappedKeysProduceNothing() {
        val userId = UUID.randomUUID()
        assertNull(DomainEventMapping.map("user.status.changed", payload("userId" to userId)))
        assertNull(DomainEventMapping.map("class.session.scheduled", payload("batchId" to UUID.randomUUID())))
        assertNull(DomainEventMapping.map("course.enrollment.created", payload("studentId" to userId)))
        assertNull(DomainEventMapping.map("appointment.rescheduled", payload("appointmentId" to UUID.randomUUID())))
        assertNull(DomainEventMapping.map("test.cancelled", payload("studentId" to userId)))
        assertNull(DomainEventMapping.map("payment.invoice.created", payload("studentId" to userId)))
    }

    @Test
    fun mapsEachClassSessionToItsRecordedRosterOnce() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000d011")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000d012")
        val recipients = listOf(Recipient(studentId, ""), Recipient(instructorId, ""))
        val payload =
            JsonNodeFactory.instance.objectNode().apply {
                putArray("recipientIds")
                    .add(studentId.toString())
                    .add("not-a-uuid")
                    .add(instructorId.toString())
                    .add(studentId.toString())
                put("sessionDate", "2026-11-03")
                put("startTime", "09:00")
                put("endTime", "11:00")
                put("oldDate", "2026-11-03")
                put("newDate", "2026-11-10")
                put("oldStartTime", "09:00")
                put("newStartTime", "13:00")
                put("oldEndTime", "11:00")
                put("newEndTime", "15:00")
            }

        assertEquals(
            NotificationEventType.CLASS_SESSION_SCHEDULED to recipients,
            DomainEventMapping.map("class.session.scheduled", payload),
        )
        assertEquals(
            NotificationEventType.CLASS_SESSION_RESCHEDULED to recipients,
            DomainEventMapping.map("class.session.rescheduled", payload),
        )
        assertEquals(
            NotificationEventType.CLASS_SESSION_CANCELLED to recipients,
            DomainEventMapping.map("class.session.cancelled", payload),
        )
        assertEquals(
            mapOf("sessionDate" to "2026-11-03", "startTime" to "09:00", "endTime" to "11:00"),
            DomainEventMapping.templateValues("class.session.scheduled", payload),
        )
        assertEquals(
            mapOf(
                "oldDate" to "2026-11-03",
                "newDate" to "2026-11-10",
                "oldStartTime" to "09:00",
                "newStartTime" to "13:00",
                "oldEndTime" to "11:00",
                "newEndTime" to "15:00",
            ),
            DomainEventMapping.templateValues("class.session.rescheduled", payload),
        )
        assertEquals(
            mapOf("sessionDate" to "2026-11-03", "startTime" to "09:00", "endTime" to "11:00"),
            DomainEventMapping.templateValues("class.session.cancelled", payload),
        )
    }

    @Test
    fun relevanceInstantsComeFromReminderAndClassStarts() {
        val zone = java.time.ZoneId.of("America/New_York")

        assertEquals(
            java.time.Instant.parse("2026-11-03T14:00:00Z"),
            DomainEventMapping.relevantUntil("appointment.reminder.due", payload("startAt" to "2026-11-03T14:00:00Z"), zone),
        )
        assertEquals(
            java.time.Instant.parse("2026-11-04T15:00:00Z"),
            DomainEventMapping.relevantUntil("test.reminder.due", payload("scheduledAt" to "2026-11-04T15:00:00Z"), zone),
        )
        assertEquals(
            java.time.Instant.parse("2026-11-03T14:00:00Z"),
            DomainEventMapping.relevantUntil(
                "class.session.scheduled",
                payload("sessionDate" to "2026-11-03", "startTime" to "09:00:00"),
                zone,
            ),
        )
        assertEquals(
            java.time.Instant.parse("2026-11-10T18:00:00Z"),
            DomainEventMapping.relevantUntil(
                "class.session.rescheduled",
                payload("newDate" to "2026-11-10", "newStartTime" to "13:00:00"),
                zone,
            ),
        )
        assertNull(
            DomainEventMapping.relevantUntil("appointment.created", payload("startAt" to "2026-11-03T14:00:00Z"), zone),
        )
        assertNull(DomainEventMapping.relevantUntil("payment.reminder.due", payload(), zone))
        assertNull(DomainEventMapping.relevantUntil("test.reminder.due", payload("scheduledAt" to "not-a-time"), zone))
    }

    @Test
    fun appointmentRemindersCarryTheirAppointmentId() {
        val appointmentId = UUID.randomUUID()

        assertEquals(
            appointmentId,
            DomainEventMapping.appointmentId("appointment.reminder.due", payload("appointmentId" to appointmentId)),
        )
        assertNull(DomainEventMapping.appointmentId("appointment.created", payload("appointmentId" to appointmentId)))
        assertNull(DomainEventMapping.appointmentId("appointment.reminder.due", payload()))
    }

    @Test
    fun rescheduledAppointmentsNameTheSupersededStart() {
        val appointmentId = UUID.randomUUID()
        val payload =
            payload(
                "appointmentId" to appointmentId,
                "oldStart" to "2026-11-03T14:00:00Z",
                "newStart" to "2026-11-04T14:00:00Z",
            )

        assertNull(DomainEventMapping.supersededAppointment(payload))
        val supersededEventId = UUID.randomUUID()
        assertEquals(
            supersededEventId,
            DomainEventMapping
                .supersededAppointment(
                    payload(
                        "appointmentId" to appointmentId,
                        "oldStart" to "2026-11-03T14:00:00Z",
                        "newStart" to "2026-11-04T14:00:00Z",
                        "supersededReminderEventId" to supersededEventId,
                    ),
                )?.third,
        )
        assertNull(DomainEventMapping.supersededAppointment(payload("appointmentId" to appointmentId)))
    }

    @Test
    fun aMoveThatSupersededNoReminderSupersedesNothing() {
        val payload =
            payload(
                "appointmentId" to UUID.randomUUID(),
                "oldStart" to "2026-11-03T14:00:00Z",
                "newStart" to "2026-11-04T14:00:00Z",
            )
        // No supersededReminderEventId field: a legacy event, and an explicit null from the
        // current producer both mean no reminder is identified as superseded.
        assertNull(DomainEventMapping.supersededAppointment(payload))

        val explicitNull =
            JsonNodeFactory.instance.objectNode().apply {
                put("appointmentId", UUID.randomUUID().toString())
                put("oldStart", "2026-11-03T14:00:00Z")
                put("newStart", "2026-11-04T14:00:00Z")
                putNull("supersededReminderEventId")
            }
        assertNull(DomainEventMapping.supersededAppointment(explicitNull))
    }

    @Test
    fun anEndTimeOnlyRescheduleSupersedesNothing() {
        val payload =
            payload(
                "appointmentId" to UUID.randomUUID(),
                "oldStart" to "2026-11-03T14:00:00Z",
                "newStart" to "2026-11-03T14:00:00Z",
            )

        assertNull(DomainEventMapping.supersededAppointment(payload))
    }

    @Test
    fun rescheduledTestsNameTheSupersededStart() {
        val testId = UUID.randomUUID()
        val payload =
            payload(
                "testId" to testId,
                "oldTime" to "2026-11-03T14:00:00Z",
                "newTime" to "2026-11-04T14:00:00Z",
            )

        assertNull(DomainEventMapping.supersededTest(payload))
        val supersededEventId = UUID.randomUUID()
        assertEquals(
            Triple(testId, Instant.parse("2026-11-03T14:00:00Z"), supersededEventId),
            DomainEventMapping.supersededTest(
                payload(
                    "testId" to testId,
                    "oldTime" to "2026-11-03T14:00:00Z",
                    "newTime" to "2026-11-04T14:00:00Z",
                    "supersededReminderEventId" to supersededEventId,
                ),
            ),
        )
        assertNull(DomainEventMapping.supersededTest(payload("testId" to testId)))
    }

    @Test
    fun aTestMoveThatSupersededNoReminderSupersedesNothing() {
        val payload =
            payload(
                "testId" to UUID.randomUUID(),
                "oldTime" to "2026-11-03T14:00:00Z",
                "newTime" to "2026-11-04T14:00:00Z",
            )
        // No supersededReminderEventId field: a legacy event, and an explicit null from the
        // current producer both mean no reminder is identified as superseded.
        assertNull(DomainEventMapping.supersededTest(payload))

        val explicitNull =
            JsonNodeFactory.instance.objectNode().apply {
                put("testId", UUID.randomUUID().toString())
                put("oldTime", "2026-11-03T14:00:00Z")
                put("newTime", "2026-11-04T14:00:00Z")
                putNull("supersededReminderEventId")
            }
        assertNull(DomainEventMapping.supersededTest(explicitNull))
    }

    @Test
    fun reschedulingATestToTheSameTimeStillSupersedesTheClearedReminder() {
        // The producer publishes the id only when it cleared the reminder (a moved start, or a
        // cancelled test reopened at the same start), so its presence alone supersedes.
        val testId = UUID.randomUUID()
        val supersededEventId = UUID.randomUUID()
        val payload =
            payload(
                "testId" to testId,
                "oldTime" to "2026-11-03T14:00:00Z",
                "newTime" to "2026-11-03T14:00:00Z",
                "supersededReminderEventId" to supersededEventId,
            )

        assertEquals(
            Triple(testId, Instant.parse("2026-11-03T14:00:00Z"), supersededEventId),
            DomainEventMapping.supersededTest(payload),
        )
    }

    @Test
    fun testRemindersNameTheirTest() {
        val testId = UUID.randomUUID()
        val payload = payload("testId" to testId, "scheduledAt" to "2026-11-03T14:00:00Z")

        assertEquals(testId, DomainEventMapping.testId("test.reminder.due", payload))
        assertNull(DomainEventMapping.testId("test.scheduled", payload))
        assertNull(DomainEventMapping.testId("appointment.reminder.due", payload))
    }

    private fun payload(vararg fields: Pair<String, Any>) =
        JsonNodeFactory.instance.objectNode().apply {
            fields.forEach { (name, value) -> put(name, value.toString()) }
        }
}
