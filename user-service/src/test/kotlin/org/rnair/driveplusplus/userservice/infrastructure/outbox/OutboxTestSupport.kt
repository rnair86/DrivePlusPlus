package org.rnair.driveplusplus.userservice.infrastructure.outbox

import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import java.util.UUID

/** Reads and cleans outbox state in its own transactions so tests see only committed data. */
@ApplicationScoped
class OutboxTestSupport(
    private val em: EntityManager,
) {
    fun count(
        sql: String,
        vararg params: Any,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            val q = em.createNativeQuery(sql)
            params.forEachIndexed { i, p -> q.setParameter(i + 1, p) }
            (q.singleResult as Number).toLong()
        }

    fun accountCount(email: String) = count("select count(*) from user_accounts where email = ?1", email)

    fun outboxCount(
        eventType: String,
        payloadKey: String,
        payloadValue: String,
    ) = count(
        "select count(*) from outbox_events where event_type = ?1 and payload ->> '$payloadKey' = ?2",
        eventType,
        payloadValue,
    )

    fun row(eventId: UUID): Array<*> =
        QuarkusTransaction.requiringNew().call {
            em
                .createNativeQuery(
                    "select published_at is not null, attempts, last_error, cast(payload as text) from outbox_events where event_id = ?1",
                ).setParameter(1, eventId)
                .singleResult as Array<*>
        }

    /** First row of an arbitrary query, read in its own transaction. */
    fun single(
        sql: String,
        vararg params: Any,
    ): Array<*> =
        QuarkusTransaction.requiringNew().call {
            val q = em.createNativeQuery(sql)
            params.forEachIndexed { i, p -> q.setParameter(i + 1, p) }
            // Hibernate returns a bare value, not an array, for a one-column query
            q.singleResult.let { if (it is Array<*>) it else arrayOf(it) }
        }

    fun execute(
        sql: String,
        vararg params: Any,
    ) = QuarkusTransaction.requiringNew().run {
        val q = em.createNativeQuery(sql)
        params.forEachIndexed { i, p -> q.setParameter(i + 1, p) }
        q.executeUpdate()
    }

    fun eventIdsByPayload(
        payloadKey: String,
        payloadValue: String,
    ): List<UUID> =
        QuarkusTransaction.requiringNew().call {
            em
                .createNativeQuery("select event_id from outbox_events where payload ->> '$payloadKey' = ?1 order by id")
                .setParameter(1, payloadValue)
                .resultList
                .map { it as UUID }
        }

    fun deleteOutbox(eventIds: Collection<UUID>) {
        QuarkusTransaction.requiringNew().run {
            eventIds.forEach {
                em.createNativeQuery("delete from outbox_events where event_id = ?1").setParameter(1, it).executeUpdate()
            }
        }
    }

    fun deleteUsers(userIds: Collection<UUID>) {
        QuarkusTransaction.requiringNew().run {
            userIds.forEach {
                listOf("instructor_specialties", "instructor_profiles", "student_profiles", "refresh_tokens").forEach { table ->
                    em.createNativeQuery("delete from $table where user_id = ?1").setParameter(1, it).executeUpdate()
                }
                em.createNativeQuery("delete from user_accounts where id = ?1").setParameter(1, it).executeUpdate()
            }
        }
    }
}
