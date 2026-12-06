package com.rnair.drivingplusplus.outbox

import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class OutboxRow(
    val id: Long,
    val eventId: UUID,
    val eventType: String,
    val occurredAt: Instant,
    val version: String,
    val source: String,
    val correlationId: String?,
    val payloadJson: String,
)

/** All methods must run inside a transaction. The claim holds its row lock until that transaction ends. */
@ApplicationScoped
class OutboxRepository(
    private val em: EntityManager,
) {
    fun insert(row: OutboxRow) {
        em
            .createNativeQuery(
                """
                insert into outbox_events (event_id, event_type, occurred_at, version, source, correlation_id, payload)
                values (?1, ?2, ?3, ?4, ?5, ?6, cast(?7 as jsonb))
                """.trimIndent(),
            ).setParameter(1, row.eventId)
            .setParameter(2, row.eventType)
            .setParameter(3, Timestamp.from(row.occurredAt))
            .setParameter(4, row.version)
            .setParameter(5, row.source)
            .setParameter(6, row.correlationId)
            .setParameter(7, row.payloadJson)
            .executeUpdate()
    }

    /** Locks the oldest unpublished row that is due and that no other transaction holds. Backed-off rows are skipped. */
    fun claimNext(): OutboxRow? =
        em
            .createNativeQuery(
                """
                select id, event_id, event_type, occurred_at, version, source, correlation_id, cast(payload as text)
                from outbox_events
                where published_at is null and suppressed_at is null and next_attempt_at <= clock_timestamp()
                order by id
                limit 1
                for update skip locked
                """.trimIndent(),
            ).resultList
            .firstOrNull()
            ?.let { r ->
                r as Array<*>
                OutboxRow(
                    id = (r[0] as Number).toLong(),
                    eventId = r[1] as UUID,
                    eventType = r[2] as String,
                    occurredAt = r[3] as Instant,
                    version = r[4] as String,
                    source = r[5] as String,
                    correlationId = r[6] as String?,
                    payloadJson = r[7] as String,
                )
            }

    fun markPublished(id: Long) {
        em
            .createNativeQuery(
                "update outbox_events set published_at = now(), attempts = attempts + 1, last_attempt_at = now(), last_error = null where id = ?1",
            ).setParameter(1, id)
            .executeUpdate()
    }

    /** Terminal outcome for an event the owning service chose not to send. It is never recorded as published. */
    fun markSuppressed(id: Long) {
        em
            .createNativeQuery("update outbox_events set suppressed_at = clock_timestamp(), last_error = null where id = ?1")
            .setParameter(1, id)
            .executeUpdate()
    }

    /**
     * Schedules the next attempt base * 2^(failed attempts so far), capped at max. The delay starts when the
     * failure is recorded (clock_timestamp), not when the transaction began, so a slow send still waits.
     * The exponent is capped at 20 to keep the bigint arithmetic from overflowing.
     * Rows that were published or suppressed in the meantime are left alone: the failure may be recorded after
     * the claim lock was released, and another relay can have finished the row by then.
     */
    fun markFailed(
        id: Long,
        error: String,
        backoffBase: Duration,
        backoffMax: Duration,
    ): Int =
        em
            .createNativeQuery(
                """
                update outbox_events
                set attempts = attempts + 1,
                    last_attempt_at = clock_timestamp(),
                    last_error = ?2,
                    next_attempt_at = clock_timestamp() +
                        least(?3 * (cast(1 as bigint) << least(attempts, 20)), ?4) * interval '1 millisecond'
                where id = ?1 and published_at is null and suppressed_at is null
                """.trimIndent(),
            ).setParameter(1, id)
            .setParameter(2, error)
            .setParameter(3, backoffBase.toMillis())
            .setParameter(4, backoffMax.toMillis())
            .executeUpdate()

    /** Deletes up to limit published or suppressed rows that finished before the cutoff, skipping rows another transaction holds. Returns how many. */
    fun deleteFinishedBefore(
        cutoff: Instant,
        limit: Int,
    ): Int =
        em
            .createNativeQuery(
                """
                delete from outbox_events where id in (
                    select id from outbox_events
                    where published_at < ?1 or suppressed_at < ?1
                    order by id
                    limit ?2
                    for update skip locked
                )
                """.trimIndent(),
            ).setParameter(1, Timestamp.from(cutoff))
            .setParameter(2, limit)
            .executeUpdate()
}
