package org.rnair.driveplusplus.notificationservice.infrastructure.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.repository.DeliveryClaim
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.NotificationLogJpaEntity
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.PreferenceCacheJpaEntity
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.PreferenceCacheKey
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.TemplateJpaEntity
import org.rnair.driveplusplus.notificationservice.infrastructure.mappers.NotificationLogMapper
import org.rnair.driveplusplus.notificationservice.infrastructure.mappers.TemplateMapper
import java.time.Duration
import java.time.Instant
import java.util.UUID

@ApplicationScoped
class PanacheNotificationLogRepository :
    NotificationLogRepository,
    PanacheRepositoryBase<NotificationLogJpaEntity, UUID> {
    override fun existsFor(
        sourceEventId: UUID,
        userId: UUID,
        channel: NotificationChannel,
    ) = count(
        "sourceEventId = ?1 and userId = ?2 and channel = ?3",
        sourceEventId,
        userId,
        channel,
    ) > 0

    override fun save(entry: NotificationLogEntry): NotificationLogEntry {
        val entity = NotificationLogMapper.toEntity(entry)
        persist(entity)
        return NotificationLogMapper.toDomain(entity)
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun beginClaim(
        draft: NotificationLogEntry,
        now: Instant,
        lease: Duration,
        dedupWindow: Duration,
    ): DeliveryClaim {
        val inserted =
            getEntityManager()
                .createNativeQuery(
                    """
                    INSERT INTO notification_log (
                        id, user_id, source_event_id, event_type, channel, status,
                        provider_message_id, sent_at, error_message, provider_key, claimed_at
                    ) VALUES (?1, ?2, ?3, ?4, ?5, 'CLAIMED', NULL, ?6, NULL, ?7, ?6)
                    ON CONFLICT (source_event_id, user_id, channel) DO NOTHING
                    """.trimIndent(),
                ).setParameter(1, draft.id)
                .setParameter(2, draft.userId)
                .setParameter(3, draft.sourceEventId)
                .setParameter(4, draft.eventType.name)
                .setParameter(5, draft.channel.name)
                .setParameter(6, now)
                .setParameter(7, draft.providerKey)
                .executeUpdate() == 1
        if (inserted) return DeliveryClaim.Ready(draft.copy(claimedAt = now, sentAt = now))
        val existing =
            find(
                "sourceEventId = ?1 and userId = ?2 and channel = ?3",
                draft.sourceEventId,
                draft.userId,
                draft.channel,
            ).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult() ?: return DeliveryClaim.Skip
        if (existing.status != DeliveryStatus.CLAIMED) return DeliveryClaim.Skip
        if (now.isAfter(existing.claimedAt.plus(dedupWindow))) {
            existing.status = DeliveryStatus.UNCERTAIN
            existing.errorMessage = "acceptance unknown after deduplication window"
            return DeliveryClaim.RecordedUncertain
        }
        if (now.isBefore(existing.claimedAt.plus(lease))) return DeliveryClaim.Skip
        val taken =
            getEntityManager()
                .createNativeQuery(
                    """
                    UPDATE notification_log SET claimed_at = ?1
                    WHERE id = ?2 AND status = 'CLAIMED' AND claimed_at = ?3
                    """.trimIndent(),
                ).setParameter(1, now)
                .setParameter(2, existing.id)
                .setParameter(3, existing.claimedAt)
                .executeUpdate() == 1
        if (!taken) return DeliveryClaim.Skip
        existing.claimedAt = now
        return DeliveryClaim.Ready(NotificationLogMapper.toDomain(existing))
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun finishClaim(
        id: UUID,
        status: DeliveryStatus,
        providerMessageId: String?,
        errorMessage: String?,
    ) {
        val entity = findById(id) ?: return
        entity.status = status
        entity.providerMessageId = providerMessageId
        entity.errorMessage = errorMessage
    }

    override fun history(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ): List<NotificationLogEntry> {
        val parts = mutableListOf<String>()
        val params = mutableListOf<Any>()

        fun bind(
            expression: String,
            value: Any,
        ) {
            parts += expression.replace("#", "?${params.size + 1}")
            params += value
        }
        if (userId != null) bind("userId = #", userId)
        if (eventType != null) bind("eventType = #", eventType)
        if (from != null) bind("sentAt >= #", from)
        if (to != null) bind("sentAt <= #", to)
        val query =
            if (parts.isEmpty()) {
                findAll()
            } else {
                find(parts.joinToString(" and "), *params.toTypedArray())
            }
        return query.list().map(NotificationLogMapper::toDomain)
    }
}

@ApplicationScoped
class PanachePreferenceCacheRepository :
    PreferenceCacheRepository,
    PanacheRepositoryBase<PreferenceCacheJpaEntity, PreferenceCacheKey> {
    override fun isEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): Boolean = findOne(userId, eventType, channel)?.enabled ?: true

    // A single conditional statement decides in the database, so duplicates, older revisions and
    // concurrent deliveries all leave the highest revision. A legacy event (revision 0) only applies to a
    // key that has never held a revision, which keeps today's behaviour until the producer is upgraded.
    override fun upsert(entry: PreferenceCacheEntry): Boolean =
        getEntityManager()
            .createNativeQuery(
                """
                INSERT INTO preference_cache AS cache (user_id, event_type, channel, enabled, revision)
                VALUES (?1, ?2, ?3, ?4, ?5)
                ON CONFLICT (user_id, event_type, channel) DO UPDATE SET
                    enabled = EXCLUDED.enabled,
                    revision = EXCLUDED.revision
                WHERE EXCLUDED.revision > cache.revision
                   OR (EXCLUDED.revision = 0 AND cache.revision = 0)
                """.trimIndent(),
            ).setParameter(1, entry.userId)
            .setParameter(2, entry.eventType.name)
            .setParameter(3, entry.channel.name)
            .setParameter(4, entry.enabled)
            .setParameter(5, entry.revision)
            .executeUpdate() == 1

    private fun findOne(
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

@ApplicationScoped
class PanacheTemplateRepository :
    TemplateRepository,
    PanacheRepositoryBase<TemplateJpaEntity, UUID> {
    override fun find(
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ) = find("eventType = ?1 and channel = ?2", eventType, channel).firstResult()?.let(TemplateMapper::toDomain)

    override fun save(template: NotificationTemplate): NotificationTemplate {
        val existing = find("eventType = ?1 and channel = ?2", template.eventType, template.channel).firstResult()
        if (existing == null) {
            val entity = TemplateMapper.toEntity(template)
            persist(entity)
            return TemplateMapper.toDomain(entity)
        }
        existing.subjectTemplate = template.subjectTemplate
        existing.bodyTemplate = template.bodyTemplate
        return TemplateMapper.toDomain(existing)
    }

    override fun list() = findAll().list().map(TemplateMapper::toDomain)
}
