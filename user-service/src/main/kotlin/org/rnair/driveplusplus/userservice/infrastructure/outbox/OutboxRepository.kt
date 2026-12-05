package org.rnair.driveplusplus.userservice.infrastructure.outbox

import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import java.sql.Timestamp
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

    /** Locks the oldest unpublished row that no other transaction holds. */
    fun claimNext(): OutboxRow? =
        em
            .createNativeQuery(
                """
                select id, event_id, event_type, occurred_at, version, source, correlation_id, cast(payload as text)
                from outbox_events
                where published_at is null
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

    fun markFailed(
        id: Long,
        error: String,
    ) {
        em
            .createNativeQuery(
                "update outbox_events set attempts = attempts + 1, last_attempt_at = now(), last_error = ?2 where id = ?1",
            ).setParameter(1, id)
            .setParameter(2, error)
            .executeUpdate()
    }
}
