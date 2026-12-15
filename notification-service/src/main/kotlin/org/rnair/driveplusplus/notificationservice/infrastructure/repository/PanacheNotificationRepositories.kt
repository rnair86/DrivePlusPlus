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
import org.rnair.driveplusplus.notificationservice.core.repository.ClaimOutcome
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
    ): DeliveryClaim {
        val inserted =
            getEntityManager()
                .createNativeQuery(
                    """
                    INSERT INTO notification_log (
                        id, user_id, source_event_id, event_type, channel, status,
                        provider_message_id, sent_at, error_message, provider_key, claimed_at, appointment_id, source_occurred_at,
                        relevant_until, test_id
                    ) VALUES (?1, ?2, ?3, ?4, ?5, 'CLAIMED', NULL, ?6, NULL, ?7, ?6, ?8, ?9, ?10, ?11)
                    ON CONFLICT (source_event_id, user_id, channel) DO NOTHING
                    """.trimIndent(),
                ).setParameter(1, draft.id)
                .setParameter(2, draft.userId)
                .setParameter(3, draft.sourceEventId)
                .setParameter(4, draft.eventType.name)
                .setParameter(5, draft.channel.name)
                .setParameter(6, now)
                .setParameter(7, draft.providerKey)
                .setParameter(8, draft.appointmentId)
                .setParameter(9, draft.sourceOccurredAt)
                .setParameter(10, draft.relevantUntil)
                .setParameter(11, draft.testId)
                .executeUpdate() == 1
        if (inserted) return DeliveryClaim.Ready(draft.copy(claimedAt = now, sentAt = now))
        val existing =
            find(
                "sourceEventId = ?1 and userId = ?2 and channel = ?3",
                draft.sourceEventId,
                draft.userId,
                draft.channel,
            ).firstResult() ?: return DeliveryClaim.Skip
        if (existing.status != DeliveryStatus.CLAIMED || existing.nextAttemptAt != null) return DeliveryClaim.Skip
        return DeliveryClaim.Ready(NotificationLogMapper.toDomain(existing))
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun withOwnedClaim(
        id: UUID,
        now: Instant,
        dedupWindow: Duration,
        action: (NotificationLogEntry) -> ClaimOutcome,
    ): ClaimOutcome? {
        val entity = find("id", id).withLock(LockModeType.PESSIMISTIC_WRITE).firstResult() ?: return null
        if (entity.status != DeliveryStatus.CLAIMED) return null
        val dedupBase = entity.firstAttemptAt ?: entity.claimedAt
        if (now.isAfter(dedupBase.plus(dedupWindow))) {
            entity.status = DeliveryStatus.UNCERTAIN
            entity.errorMessage = "acceptance unknown after deduplication window"
            return null
        }
        val outcome = action(NotificationLogMapper.toDomain(entity))
        val updated =
            getEntityManager()
                .createNativeQuery(
                    """
                    UPDATE notification_log
                    SET status = ?2, provider_message_id = ?3, error_message = ?4,
                        next_attempt_at = ?6, template_values = ?7, relevant_until = ?8,
                        attempt_count = COALESCE(?9, attempt_count),
                        first_attempt_at = COALESCE(?10, first_attempt_at),
                        retry_budget_started_at = CASE WHEN ?12 THEN ?11 ELSE retry_budget_started_at END
                    WHERE id = ?1 AND status = 'CLAIMED' AND claimed_at = ?5
                    """.trimIndent(),
                ).setParameter(1, id)
                .setParameter(2, outcome.status.name)
                .setParameter(3, outcome.providerMessageId)
                .setParameter(4, outcome.errorMessage)
                .setParameter(5, entity.claimedAt)
                .setParameter(6, outcome.nextAttemptAt)
                .setParameter(7, NotificationLogMapper.encodeValues(outcome.templateValues))
                .setParameter(8, outcome.relevantUntil)
                .setParameter(9, outcome.attemptCount)
                .setParameter(10, outcome.firstAttemptAt)
                .setParameter(11, outcome.retryBudgetStartedAt)
                .setParameter(12, outcome.updateRetryBudget)
                .executeUpdate() == 1
        if (!updated) return null
        entity.status = outcome.status
        entity.providerMessageId = outcome.providerMessageId
        entity.errorMessage = outcome.errorMessage
        entity.nextAttemptAt = outcome.nextAttemptAt
        entity.templateValues = NotificationLogMapper.encodeValues(outcome.templateValues)
        entity.relevantUntil = outcome.relevantUntil
        if (outcome.attemptCount != null) entity.attemptCount = outcome.attemptCount
        if (outcome.firstAttemptAt != null) entity.firstAttemptAt = outcome.firstAttemptAt
        if (outcome.updateRetryBudget) entity.retryBudgetStartedAt = outcome.retryBudgetStartedAt
        return outcome
    }

    override fun dueDeferred(
        now: Instant,
        limit: Int,
        staleBefore: Instant,
    ): List<NotificationLogEntry> =
        find(
            """
            (status = ?1 and nextAttemptAt <= ?3) or (status = ?2 and nextAttemptAt <= ?3 and claimedAt <= ?4)
            order by nextAttemptAt asc
            """.trimIndent(),
            DeliveryStatus.DEFERRED,
            DeliveryStatus.CLAIMED,
            now,
            staleBefore,
        ).page(0, limit).list().map(NotificationLogMapper::toDomain)

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun claimDeferred(
        id: UUID,
        now: Instant,
        staleBefore: Instant,
    ): NotificationLogEntry? {
        val updated =
            getEntityManager()
                .createNativeQuery(
                    """
                    UPDATE notification_log
                    SET status = 'CLAIMED', claimed_at = ?2, first_attempt_at = COALESCE(first_attempt_at, ?2)
                    WHERE id = ?1 AND next_attempt_at <= ?2
                      AND (status = 'DEFERRED' OR (status = 'CLAIMED' AND claimed_at <= ?3))
                    """.trimIndent(),
                ).setParameter(1, id)
                .setParameter(2, now)
                .setParameter(3, staleBefore)
                .executeUpdate() == 1
        if (!updated) return null
        val entity = find("id", id).firstResult() ?: return null
        // The native update bypassed the persistence context, so reload the row before mapping it.
        getEntityManager().refresh(entity)
        return NotificationLogMapper.toDomain(entity)
    }

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun expireDeferredAppointmentReminders(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ): Int =
        getEntityManager()
            .createNativeQuery(
                """
                UPDATE notification_log SET status = 'EXPIRED'
                WHERE appointment_id = ?1 AND event_type = 'APPOINTMENT_REMINDER'
                  AND relevant_until = ?2 AND status IN ('DEFERRED', 'CLAIMED')
                  AND CAST(?3 AS uuid) IS NOT NULL AND source_event_id = CAST(?3 AS uuid)
                """.trimIndent(),
            ).setParameter(1, appointmentId)
            .setParameter(2, scheduledStart)
            .setParameter(3, supersededReminderEventId)
            .executeUpdate()

    // Commits on its own so a send-time recheck can see the move before the bulk expiry below
    // waits on a row a sender is holding.
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun recordAppointmentReminderSupersession(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) {
        getEntityManager()
            .createNativeQuery(
                """
                INSERT INTO appointment_reminder_supersessions (
                    appointment_id, superseded_start, occurred_at, superseded_reminder_event_id
                ) VALUES (?1, ?2, ?3, ?4) ON CONFLICT DO NOTHING
                """.trimIndent(),
            ).setParameter(1, appointmentId)
            .setParameter(2, scheduledStart)
            .setParameter(3, supersededAt)
            .setParameter(4, supersededReminderEventId)
            .executeUpdate()
    }

    override fun isAppointmentReminderSuperseded(
        appointmentId: UUID,
        scheduledStart: Instant,
        reminderOccurredAt: Instant,
        reminderEventId: UUID,
    ): Boolean =
        getEntityManager()
            .createNativeQuery(
                """
                SELECT EXISTS (
                    SELECT 1 FROM appointment_reminder_supersessions
                    WHERE appointment_id = ?1 AND superseded_start = ?2 AND superseded_reminder_event_id = ?3
                )
                """.trimIndent(),
            ).setParameter(1, appointmentId)
            .setParameter(2, scheduledStart)
            .setParameter(3, reminderEventId)
            .singleResult as Boolean

    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun expireDeferredTestReminders(
        testId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ): Int =
        getEntityManager()
            .createNativeQuery(
                """
                UPDATE notification_log SET status = 'EXPIRED'
                WHERE test_id = ?1 AND event_type = 'TEST_REMINDER'
                  AND relevant_until = ?2 AND status IN ('DEFERRED', 'CLAIMED')
                  AND CAST(?3 AS uuid) IS NOT NULL AND source_event_id = CAST(?3 AS uuid)
                """.trimIndent(),
            ).setParameter(1, testId)
            .setParameter(2, scheduledStart)
            .setParameter(3, supersededReminderEventId)
            .executeUpdate()

    // Commits on its own so a send-time recheck can see the move before the bulk expiry below
    // waits on a row a sender is holding.
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    override fun recordTestReminderSupersession(
        testId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) {
        getEntityManager()
            .createNativeQuery(
                """
                INSERT INTO test_reminder_supersessions (
                    test_id, superseded_start, occurred_at, superseded_reminder_event_id
                ) VALUES (?1, ?2, ?3, ?4) ON CONFLICT DO NOTHING
                """.trimIndent(),
            ).setParameter(1, testId)
            .setParameter(2, scheduledStart)
            .setParameter(3, supersededAt)
            .setParameter(4, supersededReminderEventId)
            .executeUpdate()
    }

    override fun isTestReminderSuperseded(
        testId: UUID,
        scheduledStart: Instant,
        reminderOccurredAt: Instant,
        reminderEventId: UUID,
    ): Boolean =
        getEntityManager()
            .createNativeQuery(
                """
                SELECT EXISTS (
                    SELECT 1 FROM test_reminder_supersessions
                    WHERE test_id = ?1 AND superseded_start = ?2 AND superseded_reminder_event_id = ?3
                )
                """.trimIndent(),
            ).setParameter(1, testId)
            .setParameter(2, scheduledStart)
            .setParameter(3, reminderEventId)
            .singleResult as Boolean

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
    // An unspecified entry (a producer that predates quiet hours) leaves the cached window untouched;
    // a specified one writes both endpoints, so explicit nulls clear the window. The specified branch
    // also applies at equal revision: that is the same producer record (a snapshot republishing it),
    // so rewriting it backfills quiet hours on rows cached before they were propagated.
    override fun upsert(entry: PreferenceCacheEntry): Boolean =
        if (entry.quietHoursSpecified) {
            getEntityManager()
                .createNativeQuery(
                    """
                    INSERT INTO preference_cache AS cache (user_id, event_type, channel, enabled, revision, quiet_hours_start, quiet_hours_end)
                    VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                    ON CONFLICT (user_id, event_type, channel) DO UPDATE SET
                        enabled = EXCLUDED.enabled,
                        revision = EXCLUDED.revision,
                        quiet_hours_start = EXCLUDED.quiet_hours_start,
                        quiet_hours_end = EXCLUDED.quiet_hours_end
                    WHERE EXCLUDED.revision >= cache.revision
                    """.trimIndent(),
                ).setParameter(1, entry.userId)
                .setParameter(2, entry.eventType.name)
                .setParameter(3, entry.channel.name)
                .setParameter(4, entry.enabled)
                .setParameter(5, entry.revision)
                .setParameter(6, entry.quietHoursStart?.let(java.sql.Time::valueOf))
                .setParameter(7, entry.quietHoursEnd?.let(java.sql.Time::valueOf))
                .executeUpdate() == 1
        } else {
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
        }

    override fun find(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): PreferenceCacheEntry? =
        findOne(userId, eventType, channel)?.let { entity ->
            PreferenceCacheEntry(
                userId = entity.userId,
                eventType = entity.eventType,
                channel = entity.channel,
                enabled = entity.enabled,
                revision = entity.revision,
                quietHoursStart = entity.quietHoursStart,
                quietHoursEnd = entity.quietHoursEnd,
            )
        }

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
