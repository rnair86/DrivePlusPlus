package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.JsonNode
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

object DomainEventMapping {
    fun map(
        eventType: String,
        payload: JsonNode,
    ): Pair<NotificationEventType, List<Recipient>>? {
        val mapped =
            when (eventType) {
                "user.student.registered" -> {
                    typed(payload, NotificationEventType.STUDENT_REGISTERED, "studentId")
                }

                "user.instructor.registered" -> {
                    typed(payload, NotificationEventType.INSTRUCTOR_REGISTERED, "instructorId")
                }

                "appointment.created" -> {
                    typed(payload, NotificationEventType.APPOINTMENT_CREATED, "studentId", "instructorId")
                }

                "appointment.reminder.due" -> {
                    typed(payload, NotificationEventType.APPOINTMENT_REMINDER, "studentId", "instructorId")
                }

                "appointment.cancelled" -> {
                    typed(payload, NotificationEventType.APPOINTMENT_CANCELLED, "studentId")
                }

                "test.scheduled" -> {
                    typed(payload, NotificationEventType.TEST_SCHEDULED, "studentId")
                }

                "test.reminder.due" -> {
                    typed(payload, NotificationEventType.TEST_REMINDER, "studentId")
                }

                "test.result.published" -> {
                    typed(payload, NotificationEventType.TEST_RESULT_PUBLISHED, "studentId")
                }

                "payment.reminder.due" -> {
                    typed(payload, NotificationEventType.PAYMENT_DUE, "studentId")
                }

                "payment.overdue" -> {
                    typed(payload, NotificationEventType.PAYMENT_OVERDUE, "studentId")
                }

                "payment.received" -> {
                    typed(payload, NotificationEventType.PAYMENT_RECEIVED, "studentId")
                }

                "class.session.scheduled" -> {
                    NotificationEventType.CLASS_SESSION_SCHEDULED to roster(payload)
                }

                "class.session.rescheduled" -> {
                    NotificationEventType.CLASS_SESSION_RESCHEDULED to roster(payload)
                }

                "class.session.cancelled" -> {
                    NotificationEventType.CLASS_SESSION_CANCELLED to roster(payload)
                }

                else -> {
                    null
                }
            }
        return mapped?.takeIf { it.second.isNotEmpty() }
    }

    /**
     * When a deferred delivery stops being relevant: the start of the appointment, test, or class
     * session it announces. Null for events that carry no start, which never expire.
     */
    fun relevantUntil(
        eventType: String,
        payload: JsonNode,
        zone: ZoneId,
    ): Instant? =
        when (eventType) {
            "appointment.reminder.due" -> {
                instant(payload, "startAt")
            }

            "test.reminder.due" -> {
                instant(payload, "scheduledAt")
            }

            "class.session.scheduled", "class.session.cancelled" -> {
                localStart(payload, "sessionDate", "startTime", zone)
            }

            "class.session.rescheduled" -> {
                localStart(payload, "newDate", "newStartTime", zone) ?: localStart(payload, "sessionDate", "startTime", zone)
            }

            else -> {
                null
            }
        }

    /** The appointment a reminder names, so its log rows can be expired if the lesson moves. */
    fun appointmentId(
        eventType: String,
        payload: JsonNode,
    ): UUID? = if (eventType == "appointment.reminder.due") uuid(payload, "appointmentId") else null

    /**
     * The appointment, superseded start, and superseded reminder event from an
     * `appointment.rescheduled` payload. An end-time-only reschedule keeps the start, and a
     * payload that names no superseded reminder event (none was issued, or a legacy event from
     * before the producer published one) supersedes nothing identifiable, so all return null.
     */
    fun supersededAppointment(payload: JsonNode): Triple<UUID, Instant, UUID>? {
        val appointmentId = uuid(payload, "appointmentId") ?: return null
        val oldStart = instant(payload, "oldStart") ?: return null
        val newStart = instant(payload, "newStart") ?: return null
        if (newStart == oldStart) return null
        val supersededReminderEventId = uuid(payload, "supersededReminderEventId") ?: return null
        return Triple(appointmentId, oldStart, supersededReminderEventId)
    }

    /** The test a reminder names, so its log rows can be expired if the test moves. */
    fun testId(
        eventType: String,
        payload: JsonNode,
    ): UUID? = if (eventType == "test.reminder.due") uuid(payload, "testId") else null

    /**
     * The test, superseded start, and superseded reminder event from a `test.rescheduled`
     * payload. The producer publishes the id only when it cleared the queued reminder (the
     * start moved, or a cancelled test was reopened), so its presence alone supersedes; a
     * payload that names none (the reminder is still valid, none was issued, or a legacy event
     * from before the producer published one) supersedes nothing identifiable.
     */
    fun supersededTest(payload: JsonNode): Triple<UUID, Instant, UUID>? {
        val testId = uuid(payload, "testId") ?: return null
        val oldTime = instant(payload, "oldTime") ?: return null
        instant(payload, "newTime") ?: return null
        val supersededReminderEventId = uuid(payload, "supersededReminderEventId") ?: return null
        return Triple(testId, oldTime, supersededReminderEventId)
    }

    private fun instant(
        payload: JsonNode,
        field: String,
    ): Instant? = text(payload, field)?.let { runCatching { Instant.parse(it) }.getOrNull() }

    private fun localStart(
        payload: JsonNode,
        dateField: String,
        timeField: String,
        zone: ZoneId,
    ): Instant? {
        val date = text(payload, dateField)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        val time = text(payload, timeField)?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: return null
        return LocalDateTime.of(date, time).atZone(zone).toInstant()
    }

    fun templateValues(
        eventType: String,
        payload: JsonNode,
    ): Map<String, String> {
        val fields =
            when (eventType) {
                "class.session.scheduled", "class.session.cancelled" -> {
                    listOf("sessionDate", "startTime", "endTime")
                }

                "class.session.rescheduled" -> {
                    listOf("oldDate", "newDate", "oldStartTime", "newStartTime", "oldEndTime", "newEndTime")
                }

                else -> {
                    emptyList()
                }
            }
        return fields.mapNotNull { field -> text(payload, field)?.let { field to it } }.toMap()
    }

    private fun typed(
        payload: JsonNode,
        eventType: NotificationEventType,
        vararg idFields: String,
    ): Pair<NotificationEventType, List<Recipient>> = eventType to idFields.mapNotNull { recipient(payload, it) }

    private fun recipient(
        payload: JsonNode,
        idField: String,
    ): Recipient? {
        val userId = uuid(payload, idField) ?: return null
        return Recipient(userId, "")
    }

    private fun roster(payload: JsonNode): List<Recipient> {
        val ids = payload.path("recipientIds")
        if (!ids.isArray) return emptyList()
        return ids
            .mapNotNull { element ->
                if (!element.isTextual) return@mapNotNull null
                runCatching { UUID.fromString(element.asText()) }.getOrNull()
            }.distinct()
            .map { Recipient(it, "") }
    }

    private fun text(
        payload: JsonNode,
        field: String,
    ): String? {
        val node = payload.path(field)
        if (!node.isValueNode || node.isNull) return null
        return node.asText().ifEmpty { null }
    }

    private fun uuid(
        payload: JsonNode,
        field: String,
    ): UUID? {
        val text = payload.path(field).asText("")
        if (text.isEmpty()) return null
        return runCatching { UUID.fromString(text) }.getOrNull()
    }
}
