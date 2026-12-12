package org.rnair.driveplusplus.appointmentservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.outbox.Eligibility
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxRow
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import java.time.Instant
import java.util.UUID

/**
 * Drops a queued reminder when the lesson it names is no longer the current one.
 * The relay calls this inside the claim transaction.
 */
@ApplicationScoped
class AppointmentReminderEligibility(
    private val entityManager: EntityManager,
    private val objectMapper: ObjectMapper,
) : OutboxEligibility {
    override fun evaluate(row: OutboxRow): Eligibility {
        if (row.eventType != "appointment.reminder.due") return Eligibility.SEND
        val payload = objectMapper.readTree(row.payloadJson)
        val appointmentId = UUID.fromString(payload.get("appointmentId").asText())
        val scheduledStart = Instant.parse(payload.get("startAt").asText())
        val current = lock(appointmentId) ?: return Eligibility.SUPPRESS
        if (current.status != "CONFIRMED" && current.status != "RESCHEDULED") return Eligibility.SUPPRESS
        if (current.startAt != scheduledStart) return Eligibility.SUPPRESS
        if (!current.startAt.isAfter(Instant.now())) return Eligibility.SUPPRESS
        if (current.reminderEventId != row.eventId) return Eligibility.SUPPRESS
        return Eligibility.SEND
    }

    private fun lock(id: UUID): Current? {
        val rows =
            entityManager
                .createNativeQuery("SELECT status, start_at, reminder_event_id FROM appointments WHERE id = ?1 FOR UPDATE")
                .setParameter(1, id)
                .resultList
        if (rows.isEmpty()) return null
        val row = rows[0] as Array<*>
        return Current(row[0] as String, instant(row[1]), row[2] as UUID?)
    }

    private fun instant(value: Any?): Instant =
        when (value) {
            is Instant -> value
            is java.sql.Timestamp -> value.toInstant()
            is java.time.OffsetDateTime -> value.toInstant()
            else -> error("Unexpected timestamp ${value?.javaClass?.name}")
        }

    private data class Current(
        val status: String,
        val startAt: Instant,
        val reminderEventId: UUID?,
    )
}
