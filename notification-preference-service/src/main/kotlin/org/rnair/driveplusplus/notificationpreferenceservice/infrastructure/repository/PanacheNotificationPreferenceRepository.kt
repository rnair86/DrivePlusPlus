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
import java.util.UUID

@ApplicationScoped
class PanacheNotificationPreferenceRepository :
    NotificationPreferenceRepository,
    PanacheRepositoryBase<NotificationPreferenceJpaEntity, NotificationPreferenceKey> {
    override fun upsert(preference: NotificationPreference): NotificationPreference {
        val existing = findOneEntity(preference.userId, preference.eventType, preference.channel)
        val entity = existing ?: NotificationPreferenceMapper.toEntity(preference)
        entity.enabled = preference.enabled
        entity.quietHoursStart = preference.quietHoursStart
        entity.quietHoursEnd = preference.quietHoursEnd
        if (existing == null) persist(entity)
        return NotificationPreferenceMapper.toDomain(entity)
    }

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
