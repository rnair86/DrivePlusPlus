package org.rnair.driveplusplus.testservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.outbox.Eligibility
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxRow
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import java.sql.Timestamp
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Drops a queued reminder when the test it names is no longer the current, upcoming one.
 * The relay calls this inside the claim transaction.
 */
@ApplicationScoped
class TestReminderEligibility(
    private val entityManager: EntityManager,
    private val objectMapper: ObjectMapper,
) : OutboxEligibility {
    override fun evaluate(row: OutboxRow): Eligibility {
        if (row.eventType != "test.reminder.due") return Eligibility.SEND
        val payload = objectMapper.readTree(row.payloadJson)
        val testId = UUID.fromString(payload.get("testId").asText())
        val scheduledAt = Instant.parse(payload.get("scheduledAt").asText())
        val current = lock(testId) ?: return Eligibility.SUPPRESS
        val upcoming = current.status in OPEN && current.scheduledAt == scheduledAt && current.upcoming
        return if (upcoming && current.reminderEventId == row.eventId) Eligibility.SEND else Eligibility.SUPPRESS
    }

    private fun lock(id: UUID): Current? {
        val row =
            entityManager
                .createNativeQuery(
                    "SELECT status, scheduled_at, reminder_event_id FROM test_schedules WHERE id = ?1 FOR UPDATE",
                ).setParameter(1, id)
                .resultList
                .firstOrNull() as Array<*>? ?: return null
        return Current(row[0] as String, instant(row[1]), row[2] as UUID?, startsLater(id))
    }

    // A separate statement, so the clock is read after the lock is held: PostgreSQL can evaluate
    // a FOR UPDATE select list before it waits for the row.
    private fun startsLater(id: UUID): Boolean =
        entityManager
            .createNativeQuery("SELECT scheduled_at > clock_timestamp() FROM test_schedules WHERE id = ?1")
            .setParameter(1, id)
            .singleResult as Boolean

    private fun instant(value: Any?): Instant =
        when (value) {
            is Instant -> value
            is Timestamp -> value.toInstant()
            is OffsetDateTime -> value.toInstant()
            else -> error("Unexpected timestamp ${value?.javaClass?.name}")
        }

    private data class Current(
        val status: String,
        val scheduledAt: Instant,
        val reminderEventId: UUID?,
        val upcoming: Boolean,
    )

    private companion object {
        val OPEN = setOf("SCHEDULED", "RESCHEDULED")
    }
}
