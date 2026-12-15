package org.rnair.driveplusplus.notificationservice.core.models

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import java.time.Instant
import java.time.LocalTime
import java.util.UUID

enum class DeliveryStatus { SENT, FAILED, SUPPRESSED_BY_PREFERENCE, CLAIMED, UNCERTAIN, DEFERRED, EXPIRED }

data class Recipient(
    val userId: UUID,
    val address: String,
)

data class NotificationLogEntry(
    val id: UUID,
    val userId: UUID,
    val sourceEventId: UUID,
    val eventType: NotificationEventType,
    val channel: NotificationChannel,
    val status: DeliveryStatus,
    val providerMessageId: String?,
    val sentAt: Instant,
    val errorMessage: String?,
    val providerKey: UUID = UUID.randomUUID(),
    val claimedAt: Instant = sentAt,
    val nextAttemptAt: Instant? = null,
    val templateValues: Map<String, String> = emptyMap(),
    val relevantUntil: Instant? = null,
    val firstAttemptAt: Instant? = null,
    val attemptCount: Int = 0,
    val retryBudgetStartedAt: Instant? = null,
    val appointmentId: UUID? = null,
    val sourceOccurredAt: Instant? = null,
    val testId: UUID? = null,
)

data class PreferenceCacheEntry(
    val userId: UUID,
    val eventType: NotificationEventType,
    val channel: NotificationChannel,
    val enabled: Boolean,
    // 0 for entries that predate revisions and for legacy events that carry none.
    val revision: Long = 0,
    val quietHoursStart: LocalTime? = null,
    val quietHoursEnd: LocalTime? = null,
    // False only for legacy events that carry no quiet-hours fields; those keep the cached window.
    val quietHoursSpecified: Boolean = true,
)

data class NotificationTemplate(
    val id: UUID,
    val eventType: NotificationEventType,
    val channel: NotificationChannel,
    val subjectTemplate: String?,
    val bodyTemplate: String,
) {
    fun render(
        recipient: Recipient,
        values: Map<String, String> = emptyMap(),
    ): String = apply(bodyTemplate, recipient, values)

    fun renderSubject(
        recipient: Recipient,
        values: Map<String, String> = emptyMap(),
    ): String? = subjectTemplate?.let { apply(it, recipient, values) }

    private fun apply(
        template: String,
        recipient: Recipient,
        values: Map<String, String>,
    ): String {
        val withRecipient = template.replace("{{recipient}}", recipient.address)
        return values.entries.fold(withRecipient) { text, (key, value) -> text.replace("{{$key}}", value) }
    }
}

data class SendResult(
    val success: Boolean,
    val providerMessageId: String?,
    val error: String?,
    val retryable: Boolean = false,
)
