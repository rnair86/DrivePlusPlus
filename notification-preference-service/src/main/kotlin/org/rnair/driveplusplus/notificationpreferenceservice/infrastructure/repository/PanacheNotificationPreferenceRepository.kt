package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.entities.NotificationPreferenceJpaEntity
import org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.entities.NotificationPreferenceKey
import org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.mappers.NotificationPreferenceMapper
import java.time.LocalTime
import java.util.UUID

@ApplicationScoped
class PanacheNotificationPreferenceRepository :
    NotificationPreferenceRepository,
    PanacheRepositoryBase<NotificationPreferenceJpaEntity, NotificationPreferenceKey> {
    // One statement per write: the conflict path locks the row, so concurrent writers get distinct,
    // increasing revisions, and RETURNING hands back exactly the state this write stored.
    override fun upsert(preference: NotificationPreference): NotificationPreference =
        storeReturningRow(
            """
            INSERT INTO notification_preferences (
                user_id, event_type, channel, enabled, quiet_hours_start, quiet_hours_end, revision
            )
            VALUES (?1, ?2, ?3, ?4, CAST(?5 AS time), CAST(?6 AS time), 1)
            ON CONFLICT (user_id, event_type, channel) DO UPDATE SET
                enabled = EXCLUDED.enabled,
                quiet_hours_start = EXCLUDED.quiet_hours_start,
                quiet_hours_end = EXCLUDED.quiet_hours_end,
                revision = notification_preferences.revision + 1
            RETURNING $RETURNED_COLUMNS
            """.trimIndent(),
            preference.userId,
            preference.eventType,
            preference.channel,
            preference.enabled,
            preference.quietHoursStart,
            preference.quietHoursEnd,
        )

    override fun setEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference =
        storeReturningRow(
            """
            INSERT INTO notification_preferences (
                user_id, event_type, channel, enabled, quiet_hours_start, quiet_hours_end, revision
            )
            VALUES (?1, ?2, ?3, ?4, CAST(?5 AS time), CAST(?6 AS time), 1)
            ON CONFLICT (user_id, event_type, channel) DO UPDATE SET
                enabled = EXCLUDED.enabled,
                revision = notification_preferences.revision + 1
            RETURNING $RETURNED_COLUMNS
            """.trimIndent(),
            userId,
            eventType,
            channel,
            enabled,
            null,
            null,
        )

    override fun findAllPreferences() = findAll().list().map(NotificationPreferenceMapper::toDomain)

    // persist() queues a plain INSERT, written at flush. A row that already exists, from a replay,
    // a late registration, or an explicit write that landed first, raises a
    // duplicate key error and aborts the transaction. Checking first still races.
    // This statement skips existing rows in the database and never overwrites them.
    override fun insertIfAbsent(preference: NotificationPreference): Boolean =
        getEntityManager()
            .createNativeQuery(
                """
                INSERT INTO notification_preferences (
                    user_id, event_type, channel, enabled, quiet_hours_start, quiet_hours_end
                )
                VALUES (?1, ?2, ?3, ?4, CAST(?5 AS time), CAST(?6 AS time))
                ON CONFLICT (user_id, event_type, channel) DO NOTHING
                """.trimIndent(),
            ).unwrap(org.hibernate.query.Query::class.java)
            .setParameter(1, preference.userId)
            .setParameter(2, preference.eventType.name)
            .setParameter(3, preference.channel.name)
            .setParameter(4, preference.enabled)
            .setParameter(5, preference.quietHoursStart?.toString(), String::class.java)
            .setParameter(6, preference.quietHoursEnd?.toString(), String::class.java)
            .executeUpdate() == 1

    override fun findAllForUser(userId: UUID) = find("userId", userId).list().map(NotificationPreferenceMapper::toDomain)

    override fun findOne(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = findOneEntity(userId, eventType, channel)?.let(NotificationPreferenceMapper::toDomain)

    private fun storeReturningRow(
        sql: String,
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
        quietHoursStart: LocalTime?,
        quietHoursEnd: LocalTime?,
    ): NotificationPreference {
        val row =
            getEntityManager()
                .createNativeQuery(sql)
                .unwrap(org.hibernate.query.NativeQuery::class.java)
                .setParameter(1, userId)
                .setParameter(2, eventType.name)
                .setParameter(3, channel.name)
                .setParameter(4, enabled)
                .setParameter(5, quietHoursStart?.toString(), String::class.java)
                .setParameter(6, quietHoursEnd?.toString(), String::class.java)
                .singleResult as Array<*>
        return NotificationPreference(
            userId = row[0] as UUID,
            eventType = NotificationEventType.valueOf(row[1] as String),
            channel = NotificationChannel.valueOf(row[2] as String),
            enabled = row[3] as Boolean,
            quietHoursStart = (row[4] as String?)?.let(LocalTime::parse),
            quietHoursEnd = (row[5] as String?)?.let(LocalTime::parse),
            revision = (row[6] as Number).toLong(),
        )
    }

    private fun findOneEntity(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = find(
        "userId = ?1 and eventType = ?2 and channel = ?3",
        userId,
        eventType,
        channel,
    ).firstResult()
}

private const val RETURNED_COLUMNS =
    "user_id, event_type, channel, enabled, " +
        "CAST(quiet_hours_start AS varchar), CAST(quiet_hours_end AS varchar), revision"
