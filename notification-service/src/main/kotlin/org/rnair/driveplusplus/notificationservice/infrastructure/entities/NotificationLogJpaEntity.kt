package org.rnair.driveplusplus.notificationservice.infrastructure.entities

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import com.rnair.drivingplusplus.commons.persistence.BaseJpaEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Table
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "notification_log")
class NotificationLogJpaEntity : BaseJpaEntity() {
    @Column(name = "user_id")
    lateinit var userId: UUID

    @Column(name = "source_event_id")
    lateinit var sourceEventId: UUID

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type")
    lateinit var eventType: NotificationEventType

    @Enumerated(EnumType.STRING)
    lateinit var channel: NotificationChannel

    @Enumerated(EnumType.STRING)
    lateinit var status: DeliveryStatus

    @Column(name = "provider_message_id")
    var providerMessageId: String? = null

    @Column(name = "sent_at")
    lateinit var sentAt: Instant

    @Column(name = "error_message")
    var errorMessage: String? = null

    @Column(name = "provider_key")
    lateinit var providerKey: UUID

    @Column(name = "claimed_at")
    lateinit var claimedAt: Instant

    @Column(name = "next_attempt_at")
    var nextAttemptAt: Instant? = null

    @Column(name = "template_values")
    var templateValues: String? = null

    @Column(name = "relevant_until")
    var relevantUntil: Instant? = null

    @Column(name = "first_attempt_at")
    var firstAttemptAt: Instant? = null

    @Column(name = "attempt_count")
    var attemptCount: Int = 0

    @Column(name = "retry_budget_started_at")
    var retryBudgetStartedAt: Instant? = null

    @Column(name = "appointment_id")
    var appointmentId: UUID? = null

    @Column(name = "source_occurred_at")
    var sourceOccurredAt: Instant? = null

    @Column(name = "test_id")
    var testId: UUID? = null
}
