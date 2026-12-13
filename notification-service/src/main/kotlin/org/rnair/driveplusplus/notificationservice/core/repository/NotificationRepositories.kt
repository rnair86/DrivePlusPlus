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

    /**
     * Inserts a new claim, or returns the existing one when a crashed send left it CLAIMED with no
     * retry schedule. A CLAIMED row that already has a next attempt belongs to the deferred worker.
     */
    fun beginClaim(
        draft: NotificationLogEntry,
        now: Instant,
    ): DeliveryClaim

    /**
     * Locks a CLAIMED row for the whole provider call. The dedup deadline is the first-attempt time
     * when the row has one (deferred retries do not move it), otherwise the original claimed_at,
     * which is not moved here. A row this worker no longer owns is left unchanged.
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

    /**
     * Deferred rows whose earliest send time has arrived, earliest first, plus CLAIMED rows abandoned
     * by a dead worker (claimed before [staleBefore] and still carrying a due next-attempt time).
     */
    fun dueDeferred(
        now: Instant,
        limit: Int,
        staleBefore: Instant,
    ): List<NotificationLogEntry>

    /**
     * Atomically moves one due DEFERRED row (or an abandoned CLAIMED one) back to CLAIMED with a fresh
     * claimed-at, so exactly one worker owns the send attempt. The first-attempt time is set once and
     * never moved, so the dedup deadline survives retries. Returns the claimed row, or null when
     * another worker won it.
     */
    fun claimDeferred(
        id: UUID,
        now: Instant,
        staleBefore: Instant,
    ): NotificationLogEntry?

    /**
     * Expires pending appointment-reminder rows that name [scheduledStart] for [appointmentId]
     * and were issued at or before [supersededAt]: the appointment moved away from that start,
     * so those reminders are obsolete. Returns the rows expired.
     */
    fun expireDeferredAppointmentReminders(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ): Int

    /** Remembers that [scheduledStart] for [appointmentId] stopped being current at [supersededAt]. */
    fun recordAppointmentReminderSupersession(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    )

    /**
     * Whether the reminder identified by [reminderEventId] (issued at [reminderOccurredAt]) names
     * a start that has been superseded. A supersession that names the reminder event id decides
     * by id alone, because producer clocks need not agree on the order of moves and reminders;
     * one without an id falls back to superseding reminders issued at or before it.
     */
    fun isAppointmentReminderSuperseded(
        appointmentId: UUID,
        scheduledStart: Instant,
        reminderOccurredAt: Instant,
        reminderEventId: UUID,
    ): Boolean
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
    val attemptCount: Int? = null,
    val firstAttemptAt: Instant? = null,
    val retryBudgetStartedAt: Instant? = null,
    val updateRetryBudget: Boolean = false,
)

sealed interface DeliveryClaim {
    data class Ready(
        val entry: NotificationLogEntry,
    ) : DeliveryClaim

    data object Skip : DeliveryClaim

    data object RecordedUncertain : DeliveryClaim
}
