package org.rnair.driveplusplus.notificationservice.core.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.models.SendResult
import java.time.Duration
import java.time.Instant
import java.util.UUID

interface NotificationLogRepository {
    fun existsFor(
        sourceEventId: UUID,
        userId: UUID,
        channel: NotificationChannel,
    ): Boolean

    fun save(entry: NotificationLogEntry): NotificationLogEntry

    fun beginClaim(
        draft: NotificationLogEntry,
        now: Instant,
    ): DeliveryClaim

    /**
     * Locks a CLAIMED row for the whole provider call. The original claimed_at is the deduplication
     * deadline and is not moved. A row this worker no longer owns is left unchanged.
     */
    fun withOwnedClaim(
        id: UUID,
        now: Instant,
        dedupWindow: Duration,
        action: (NotificationLogEntry) -> ClaimOutcome,
    ): ClaimOutcome?

    fun history(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ): List<NotificationLogEntry>

    /** Deferred rows whose earliest send time has arrived, earliest first. */
    fun dueDeferred(
        now: Instant,
        limit: Int,
    ): List<NotificationLogEntry>

    /**
     * Atomically moves one due DEFERRED row back to CLAIMED with a fresh claimed-at, so exactly one
     * worker owns the send attempt. Returns the claimed row, or null when another worker won it.
     */
    fun claimDeferred(
        id: UUID,
        now: Instant,
    ): NotificationLogEntry?
}

interface PreferenceCacheRepository {
    fun isEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): Boolean

    /** Applies the entry only if its revision advances the cached one. Returns whether it was applied. */
    fun upsert(entry: PreferenceCacheEntry): Boolean

    fun find(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): PreferenceCacheEntry?
}

interface TemplateRepository {
    fun find(
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): NotificationTemplate?

    fun save(template: NotificationTemplate): NotificationTemplate

    fun list(): List<NotificationTemplate>
}

interface NotificationSender {
    fun send(
        channel: NotificationChannel,
        recipient: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult
}

data class ClaimOutcome(
    val status: DeliveryStatus,
    val providerMessageId: String?,
    val errorMessage: String?,
    val nextAttemptAt: Instant? = null,
    val templateValues: Map<String, String> = emptyMap(),
    val relevantUntil: Instant? = null,
)

sealed interface DeliveryClaim {
    data class Ready(
        val entry: NotificationLogEntry,
    ) : DeliveryClaim

    data object Skip : DeliveryClaim

    data object RecordedUncertain : DeliveryClaim
}
