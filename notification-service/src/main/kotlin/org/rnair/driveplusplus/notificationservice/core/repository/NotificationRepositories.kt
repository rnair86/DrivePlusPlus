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
        lease: Duration,
        dedupWindow: Duration,
    ): DeliveryClaim

    fun finishClaim(
        id: UUID,
        status: DeliveryStatus,
        providerMessageId: String?,
        errorMessage: String?,
    )

    fun history(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ): List<NotificationLogEntry>
}

interface PreferenceCacheRepository {
    fun isEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): Boolean

    /** Applies the entry only if its revision advances the cached one. Returns whether it was applied. */
    fun upsert(entry: PreferenceCacheEntry): Boolean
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

sealed interface DeliveryClaim {
    data class Ready(
        val entry: NotificationLogEntry,
    ) : DeliveryClaim

    data object Skip : DeliveryClaim

    data object RecordedUncertain : DeliveryClaim
}
