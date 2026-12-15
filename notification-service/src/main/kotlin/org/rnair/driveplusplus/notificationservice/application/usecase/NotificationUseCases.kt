package org.rnair.driveplusplus.notificationservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.inject.Inject
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.models.QuietHoursCalculator
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import org.rnair.driveplusplus.notificationservice.core.repository.ClaimOutcome
import org.rnair.driveplusplus.notificationservice.core.repository.DeliveryClaim
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

data class NotificationOutcomePayload(
    val userId: UUID,
    val eventType: String,
    val channel: String,
    val providerMessageId: String?,
    val error: String?,
)

internal fun templateUnavailable(
    eventType: NotificationEventType,
    channel: NotificationChannel,
): String = "template unavailable for ${eventType.name} on ${channel.name}"

internal fun isUsableEmail(email: String): Boolean {
    if (email.isEmpty() || email.any { it.isWhitespace() || it.isISOControl() }) return false
    val at = email.indexOf('@')
    if (at <= 0 || at != email.lastIndexOf('@')) return false
    val domain = email.substring(at + 1)
    return domain.contains('.') && !domain.startsWith('.') && !domain.endsWith('.') && !domain.contains("..")
}

/** Publishes the outcome event for terminal send results; deferred, suppressed, and expired rows publish nothing. */
internal fun publishOutcome(
    publisher: DomainEventPublisher,
    claimed: NotificationLogEntry,
    outcome: ClaimOutcome,
) {
    if (outcome.status != DeliveryStatus.SENT && outcome.status != DeliveryStatus.FAILED) return
    publisher.publish(
        EventEnvelope(
            eventType = if (outcome.status == DeliveryStatus.SENT) "notification.sent" else "notification.failed",
            source = "notification-service",
            payload =
                NotificationOutcomePayload(
                    claimed.userId,
                    claimed.eventType.name,
                    claimed.channel.name,
                    outcome.providerMessageId,
                    outcome.errorMessage,
                ),
        ),
    )
}

/** Whether the identified appointment reminder names a start that has since been superseded. */
internal fun supersededReminder(
    repository: NotificationLogRepository,
    appointmentId: UUID?,
    scheduledStart: Instant?,
    reminderOccurredAt: Instant?,
    reminderEventId: UUID,
): Boolean {
    if (appointmentId == null || scheduledStart == null || reminderOccurredAt == null) return false
    return repository.isAppointmentReminderSuperseded(appointmentId, scheduledStart, reminderOccurredAt, reminderEventId)
}

/** Whether the identified test reminder names a start that has since been superseded. */
internal fun supersededTestReminder(
    repository: NotificationLogRepository,
    testId: UUID?,
    scheduledStart: Instant?,
    reminderOccurredAt: Instant?,
    reminderEventId: UUID,
): Boolean {
    if (testId == null || scheduledStart == null || reminderOccurredAt == null) return false
    return repository.isTestReminderSuperseded(testId, scheduledStart, reminderOccurredAt, reminderEventId)
}

internal fun supersededReminder(
    repository: NotificationLogRepository,
    entry: NotificationLogEntry,
): Boolean =
    supersededReminder(repository, entry.appointmentId, entry.relevantUntil, entry.sourceOccurredAt, entry.sourceEventId) ||
        supersededTestReminder(repository, entry.testId, entry.relevantUntil, entry.sourceOccurredAt, entry.sourceEventId)

internal const val MAX_TEMPORARY_ATTEMPTS = 5
internal val MAX_RETRY_ELAPSED: Duration = Duration.ofHours(1)
internal const val RETRY_WINDOW_ELAPSED = "retry window elapsed"

internal fun retryWindowElapsed(
    claimed: NotificationLogEntry,
    now: Instant,
): Boolean {
    val started = claimed.retryBudgetStartedAt ?: return false
    return now.isAfter(started.plus(MAX_RETRY_ELAPSED))
}

internal fun retryBackoff(attemptCount: Int): Duration {
    val shift = (attemptCount - 1).coerceIn(0, 3)
    return Duration.ofMinutes(1L shl shift)
}

internal fun scheduledRetry(
    claimed: NotificationLogEntry,
    now: Instant,
    errorMessage: String?,
    templateValues: Map<String, String>,
    relevantUntil: Instant?,
): ClaimOutcome {
    val attempts = claimed.attemptCount + 1
    val started = claimed.retryBudgetStartedAt ?: now
    val firstAttemptAt = claimed.firstAttemptAt ?: now
    val budgetExpired = now.isAfter(started.plus(MAX_RETRY_ELAPSED))
    if (attempts >= MAX_TEMPORARY_ATTEMPTS || budgetExpired) {
        return ClaimOutcome(
            status = DeliveryStatus.FAILED,
            providerMessageId = null,
            errorMessage = errorMessage,
            templateValues = templateValues,
            relevantUntil = relevantUntil,
            attemptCount = attempts,
            firstAttemptAt = firstAttemptAt,
            retryBudgetStartedAt = started,
            updateRetryBudget = true,
        )
    }
    return ClaimOutcome(
        status = DeliveryStatus.DEFERRED,
        providerMessageId = null,
        errorMessage = errorMessage,
        nextAttemptAt = now.plus(retryBackoff(attempts)),
        templateValues = templateValues,
        relevantUntil = relevantUntil,
        attemptCount = attempts,
        firstAttemptAt = firstAttemptAt,
        retryBudgetStartedAt = started,
        updateRetryBudget = true,
    )
}

@ApplicationScoped
class ProcessDomainEventUseCase
    @Inject
    constructor(
        private val preferenceCacheRepository: PreferenceCacheRepository,
        private val templateRepository: TemplateRepository,
        private val notificationLogRepository: NotificationLogRepository,
        private val notificationSender: NotificationSender,
        private val eventPublisher: DomainEventPublisher,
        private val recipientEmailLookup: RecipientEmailLookup,
        @param:ConfigProperty(name = "dpp.notification.dedup-window", defaultValue = "PT24H")
        private val dedupWindow: Duration,
        private val schoolZone: ZoneId,
    ) {
        @Transactional
        fun execute(
            sourceEventId: UUID,
            eventType: NotificationEventType,
            recipients: List<Recipient>,
            templateValues: Map<String, String> = emptyMap(),
            relevantUntil: Instant? = null,
            appointmentId: UUID? = null,
            testId: UUID? = null,
            sourceOccurredAt: Instant? = null,
            now: Instant = Instant.now(),
        ) {
            val channel = NotificationChannel.EMAIL
            val ready = mutableListOf<ReadyDelivery>()
            recipients.forEach { recipient ->
                val cached = preferenceCacheRepository.find(recipient.userId, eventType, channel)
                if (cached != null && !cached.enabled) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) { ClaimOutcome(DeliveryStatus.SUPPRESSED_BY_PREFERENCE, null, null) }
                    }
                    return@forEach
                }
                if (relevantUntil != null && !relevantUntil.isAfter(now)) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) { ClaimOutcome(DeliveryStatus.EXPIRED, null, null) }
                    }
                    return@forEach
                }
                if (
                    appointmentId != null && relevantUntil != null && sourceOccurredAt != null &&
                    notificationLogRepository.isAppointmentReminderSuperseded(appointmentId, relevantUntil, sourceOccurredAt, sourceEventId)
                ) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) { ClaimOutcome(DeliveryStatus.EXPIRED, null, null) }
                    }
                    return@forEach
                }
                if (
                    testId != null && relevantUntil != null && sourceOccurredAt != null &&
                    notificationLogRepository.isTestReminderSuperseded(testId, relevantUntil, sourceOccurredAt, sourceEventId)
                ) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) { ClaimOutcome(DeliveryStatus.EXPIRED, null, null) }
                    }
                    return@forEach
                }
                val template = templateRepository.find(eventType, channel)
                if (template == null) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) {
                            ClaimOutcome(DeliveryStatus.FAILED, null, templateUnavailable(eventType, channel))
                        }
                    }
                    return@forEach
                }
                val nextAllowed =
                    QuietHoursCalculator.nextAllowedSendTime(now, schoolZone, cached?.quietHoursStart, cached?.quietHoursEnd)
                if (nextAllowed != null) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) {
                            ClaimOutcome(
                                DeliveryStatus.DEFERRED,
                                null,
                                null,
                                nextAllowed,
                                templateValues,
                                relevantUntil,
                                updateRetryBudget = true,
                            )
                        }
                    }
                    return@forEach
                }
                val lookedUp = recipientEmailLookup.lookup(recipient.userId)
                if (lookedUp is EmailLookup.Unavailable) {
                    val claimed =
                        claim(recipient, sourceEventId, eventType, channel, appointmentId, testId, sourceOccurredAt, relevantUntil, now)
                    if (claimed is DeliveryClaim.Ready) {
                        owned(claimed.entry, now) { ownedEntry ->
                            scheduledRetry(ownedEntry, now, LOOKUP_UNAVAILABLE, templateValues, relevantUntil)
                        }
                    }
                    return@forEach
                }
                ready += ReadyDelivery(recipient, template, lookedUp)
            }
            ready.forEach { delivery ->
                val claim =
                    claim(
                        delivery.recipient,
                        sourceEventId,
                        eventType,
                        channel,
                        appointmentId,
                        testId,
                        sourceOccurredAt,
                        relevantUntil,
                        now,
                    )
                if (claim !is DeliveryClaim.Ready) return@forEach
                owned(claim.entry, now) { ownedEntry ->
                    // The move may have landed after the checks above; recheck under the claim,
                    // from this event's own fields, which a redelivered claim row may lack.
                    if (
                        supersededReminder(
                            notificationLogRepository,
                            appointmentId,
                            relevantUntil,
                            sourceOccurredAt,
                            sourceEventId,
                        ) ||
                        supersededTestReminder(
                            notificationLogRepository,
                            testId,
                            relevantUntil,
                            sourceOccurredAt,
                            sourceEventId,
                        )
                    ) {
                        ClaimOutcome(DeliveryStatus.EXPIRED, null, null)
                    } else {
                        when (val lookedUp = delivery.lookup) {
                            is EmailLookup.Found -> {
                                val email = lookedUp.email.trim()
                                if (!isUsableEmail(email)) {
                                    ClaimOutcome(DeliveryStatus.FAILED, null, ADDRESS_UNAVAILABLE)
                                } else {
                                    val addressed = delivery.recipient.copy(address = email)
                                    val result =
                                        notificationSender.send(
                                            channel,
                                            addressed.address,
                                            delivery.template.renderSubject(addressed, templateValues),
                                            delivery.template.render(addressed, templateValues),
                                            ownedEntry.providerKey,
                                        )
                                    if (!result.success && result.retryable) {
                                        scheduledRetry(ownedEntry, now, result.error, templateValues, relevantUntil)
                                    } else {
                                        val status = if (result.success) DeliveryStatus.SENT else DeliveryStatus.FAILED
                                        ClaimOutcome(status, result.providerMessageId, result.error)
                                    }
                                }
                            }

                            EmailLookup.Missing -> {
                                ClaimOutcome(DeliveryStatus.FAILED, null, ADDRESS_UNAVAILABLE)
                            }

                            EmailLookup.Rejected -> {
                                ClaimOutcome(DeliveryStatus.FAILED, null, LOOKUP_REJECTED)
                            }

                            EmailLookup.Unavailable -> {
                                scheduledRetry(ownedEntry, now, LOOKUP_UNAVAILABLE, templateValues, relevantUntil)
                            }
                        }
                    }
                }
            }
        }

        /**
         * The appointment moved away from [scheduledStart] at [supersededAt]: remember the move so
         * reminders processed or deferred after this are caught too, and expire pending rows now.
         */
        @Transactional
        fun expireDeferredAppointmentReminder(
            appointmentId: UUID,
            scheduledStart: Instant,
            supersededAt: Instant,
            supersededReminderEventId: UUID?,
        ) {
            if (supersededReminderEventId == null) return
            notificationLogRepository.recordAppointmentReminderSupersession(
                appointmentId,
                scheduledStart,
                supersededAt,
                supersededReminderEventId,
            )
            notificationLogRepository.expireDeferredAppointmentReminders(
                appointmentId,
                scheduledStart,
                supersededAt,
                supersededReminderEventId,
            )
        }

        /**
         * The test moved away from [scheduledStart] at [supersededAt]: remember the move so
         * reminders processed or deferred after this are caught too, and expire pending rows now.
         */
        @Transactional
        fun expireDeferredTestReminder(
            testId: UUID,
            scheduledStart: Instant,
            supersededAt: Instant,
            supersededReminderEventId: UUID?,
        ) {
            if (supersededReminderEventId == null) return
            notificationLogRepository.recordTestReminderSupersession(
                testId,
                scheduledStart,
                supersededAt,
                supersededReminderEventId,
            )
            notificationLogRepository.expireDeferredTestReminders(
                testId,
                scheduledStart,
                supersededAt,
                supersededReminderEventId,
            )
        }

        private fun owned(
            claimed: NotificationLogEntry,
            now: Instant,
            action: (NotificationLogEntry) -> ClaimOutcome,
        ) {
            val outcome = notificationLogRepository.withOwnedClaim(claimed.id, now, dedupWindow, action) ?: return
            publishOutcome(eventPublisher, claimed, outcome)
        }

        private fun claim(
            recipient: Recipient,
            sourceEventId: UUID,
            eventType: NotificationEventType,
            channel: NotificationChannel,
            appointmentId: UUID?,
            testId: UUID?,
            sourceOccurredAt: Instant?,
            relevantUntil: Instant?,
            now: Instant,
        ): DeliveryClaim =
            notificationLogRepository.beginClaim(
                logEntry(
                    recipient,
                    sourceEventId,
                    eventType,
                    channel,
                    DeliveryStatus.CLAIMED,
                    null,
                    null,
                    UUID.randomUUID(),
                    now,
                    appointmentId,
                    sourceOccurredAt,
                    relevantUntil,
                    testId,
                ),
                now,
            )

        private data class ReadyDelivery(
            val recipient: Recipient,
            val template: NotificationTemplate,
            val lookup: EmailLookup,
        )

        companion object {
            const val ADDRESS_UNAVAILABLE = "recipient address unavailable"
            const val LOOKUP_REJECTED = "recipient lookup rejected"
            const val LOOKUP_UNAVAILABLE = "recipient lookup unavailable"
        }

        private fun logEntry(
            recipient: Recipient,
            sourceEventId: UUID,
            eventType: NotificationEventType,
            channel: NotificationChannel,
            status: DeliveryStatus,
            providerMessageId: String?,
            errorMessage: String?,
            providerKey: UUID,
            claimedAt: Instant,
            appointmentId: UUID? = null,
            sourceOccurredAt: Instant? = null,
            relevantUntil: Instant? = null,
            testId: UUID? = null,
        ) = NotificationLogEntry(
            id = UUID.randomUUID(),
            userId = recipient.userId,
            sourceEventId = sourceEventId,
            eventType = eventType,
            channel = channel,
            status = status,
            providerMessageId = providerMessageId,
            sentAt = claimedAt,
            errorMessage = errorMessage,
            providerKey = providerKey,
            claimedAt = claimedAt,
            appointmentId = appointmentId,
            sourceOccurredAt = sourceOccurredAt,
            relevantUntil = relevantUntil,
            testId = testId,
        )
    }

/**
 * Sends deliveries that quiet hours deferred, once they are due. Each row is rechecked against the
 * current cache (enabled state and quiet hours) and its relevance instant before anything is sent;
 * rows that are still quiet are deferred again, stale reminders expire, and disabled preferences
 * suppress. No outer transaction: the claim transition and the outcome each commit in their own
 * REQUIRES_NEW repository transaction, so one bad row cannot roll back the batch.
 */
@ApplicationScoped
class ProcessDeferredDeliveriesUseCase
    @Inject
    constructor(
        private val preferenceCacheRepository: PreferenceCacheRepository,
        private val templateRepository: TemplateRepository,
        private val notificationLogRepository: NotificationLogRepository,
        private val notificationSender: NotificationSender,
        private val eventPublisher: DomainEventPublisher,
        private val recipientEmailLookup: RecipientEmailLookup,
        @param:ConfigProperty(name = "dpp.notification.dedup-window", defaultValue = "PT24H")
        private val dedupWindow: Duration,
        private val schoolZone: ZoneId,
    ) {
        fun execute(
            now: Instant = Instant.now(),
            limit: Int = BATCH_SIZE,
            clock: () -> Instant = { now },
        ) {
            val staleBefore = now.minus(STALE_CLAIM_AGE)
            notificationLogRepository.dueDeferred(now, limit, staleBefore).forEach { due ->
                // One bad row (or a crash mid-send, recovered later as a stale claim) must not stop the batch.
                try {
                    val claimed = notificationLogRepository.claimDeferred(due.id, now, staleBefore) ?: return@forEach
                    process(claimed, now, clock)
                } catch (e: RuntimeException) {
                    // The claimed row stays CLAIMED and is recovered once it turns stale.
                }
            }
        }

        private fun process(
            claimed: NotificationLogEntry,
            now: Instant,
            clock: () -> Instant,
        ) {
            val cached = preferenceCacheRepository.find(claimed.userId, claimed.eventType, claimed.channel)
            if (cached != null && !cached.enabled) {
                complete(claimed, now) { ClaimOutcome(DeliveryStatus.SUPPRESSED_BY_PREFERENCE, null, null) }
                return
            }
            val attemptAt = clock()
            if (claimed.relevantUntil != null && !claimed.relevantUntil.isAfter(attemptAt)) {
                complete(claimed, now) { ClaimOutcome(DeliveryStatus.EXPIRED, null, null) }
                return
            }
            if (supersededReminder(notificationLogRepository, claimed)) {
                complete(claimed, now) { ClaimOutcome(DeliveryStatus.EXPIRED, null, null) }
                return
            }
            if (retryWindowElapsed(claimed, attemptAt)) {
                complete(claimed, now) {
                    ClaimOutcome(
                        DeliveryStatus.FAILED,
                        null,
                        RETRY_WINDOW_ELAPSED,
                        attemptCount = claimed.attemptCount,
                        firstAttemptAt = claimed.firstAttemptAt,
                    )
                }
                return
            }
            val nextAllowed =
                QuietHoursCalculator.nextAllowedSendTime(attemptAt, schoolZone, cached?.quietHoursStart, cached?.quietHoursEnd)
            if (nextAllowed != null) {
                complete(claimed, now) {
                    ClaimOutcome(
                        DeliveryStatus.DEFERRED,
                        null,
                        null,
                        nextAllowed,
                        claimed.templateValues,
                        claimed.relevantUntil,
                        updateRetryBudget = true,
                    )
                }
                return
            }
            complete(claimed, now) { ownedEntry -> sendOutcome(ownedEntry, clock) }
        }

        private fun sendOutcome(
            claimed: NotificationLogEntry,
            clock: () -> Instant,
        ): ClaimOutcome {
            val template =
                templateRepository.find(claimed.eventType, claimed.channel)
                    ?: return ClaimOutcome(
                        DeliveryStatus.FAILED,
                        null,
                        templateUnavailable(claimed.eventType, claimed.channel),
                    )
            val lookedUp = recipientEmailLookup.lookup(claimed.userId)
            // The move may have landed during the lookup; recheck under the owned claim.
            if (supersededReminder(notificationLogRepository, claimed)) {
                return ClaimOutcome(
                    DeliveryStatus.EXPIRED,
                    null,
                    null,
                    templateValues = claimed.templateValues,
                    relevantUntil = claimed.relevantUntil,
                )
            }
            return when (lookedUp) {
                is EmailLookup.Unavailable -> {
                    val attemptAt = clock()
                    deadlineOutcome(claimed, attemptAt)
                        ?: scheduledRetry(
                            claimed,
                            attemptAt,
                            ProcessDomainEventUseCase.LOOKUP_UNAVAILABLE,
                            claimed.templateValues,
                            claimed.relevantUntil,
                        )
                }

                EmailLookup.Missing -> {
                    ClaimOutcome(DeliveryStatus.FAILED, null, ProcessDomainEventUseCase.ADDRESS_UNAVAILABLE)
                }

                EmailLookup.Rejected -> {
                    ClaimOutcome(DeliveryStatus.FAILED, null, ProcessDomainEventUseCase.LOOKUP_REJECTED)
                }

                is EmailLookup.Found -> {
                    val email = lookedUp.email.trim()
                    if (!isUsableEmail(email)) {
                        ClaimOutcome(DeliveryStatus.FAILED, null, ProcessDomainEventUseCase.ADDRESS_UNAVAILABLE)
                    } else {
                        val attemptAt = clock()
                        deadlineOutcome(claimed, attemptAt)
                            ?: run {
                                val recipient = Recipient(claimed.userId, email)
                                val result =
                                    notificationSender.send(
                                        claimed.channel,
                                        email,
                                        template.renderSubject(recipient, claimed.templateValues),
                                        template.render(recipient, claimed.templateValues),
                                        claimed.providerKey,
                                    )
                                when {
                                    result.success -> {
                                        ClaimOutcome(DeliveryStatus.SENT, result.providerMessageId, null)
                                    }

                                    result.retryable -> {
                                        scheduledRetry(
                                            claimed,
                                            clock(),
                                            result.error,
                                            claimed.templateValues,
                                            claimed.relevantUntil,
                                        )
                                    }

                                    else -> {
                                        ClaimOutcome(DeliveryStatus.FAILED, null, result.error)
                                    }
                                }
                            }
                    }
                }
            }
        }

        private fun deadlineOutcome(
            claimed: NotificationLogEntry,
            attemptAt: Instant,
        ): ClaimOutcome? {
            if (claimed.relevantUntil != null && !claimed.relevantUntil.isAfter(attemptAt)) {
                return ClaimOutcome(
                    DeliveryStatus.EXPIRED,
                    null,
                    null,
                    templateValues = claimed.templateValues,
                    relevantUntil = claimed.relevantUntil,
                )
            }
            if (retryWindowElapsed(claimed, attemptAt)) {
                return ClaimOutcome(
                    DeliveryStatus.FAILED,
                    null,
                    RETRY_WINDOW_ELAPSED,
                    attemptCount = claimed.attemptCount,
                    firstAttemptAt = claimed.firstAttemptAt,
                )
            }
            return null
        }

        private fun complete(
            claimed: NotificationLogEntry,
            now: Instant,
            action: (NotificationLogEntry) -> ClaimOutcome,
        ) {
            val outcome = notificationLogRepository.withOwnedClaim(claimed.id, now, dedupWindow, action) ?: return
            publishOutcome(eventPublisher, claimed, outcome)
        }

        companion object {
            const val BATCH_SIZE = 50
            val STALE_CLAIM_AGE: Duration = Duration.ofMinutes(5)
        }
    }

@ApplicationScoped
class UpdatePreferenceCacheUseCase(
    private val repository: PreferenceCacheRepository,
) {
    @Transactional
    fun execute(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
        revision: Long,
        quietHoursStart: LocalTime? = null,
        quietHoursEnd: LocalTime? = null,
        quietHoursSpecified: Boolean = true,
    ) = repository.upsert(
        PreferenceCacheEntry(
            userId,
            eventType,
            channel,
            enabled,
            revision,
            quietHoursStart,
            quietHoursEnd,
            quietHoursSpecified,
        ),
    )
}

@ApplicationScoped
class GetNotificationHistoryUseCase(
    private val repository: NotificationLogRepository,
) {
    fun execute(
        userId: UUID?,
        eventType: NotificationEventType?,
        from: Instant?,
        to: Instant?,
    ) = repository.history(userId, eventType, from, to)
}

@ApplicationScoped
class UpdateTemplateUseCase(
    private val repository: TemplateRepository,
) {
    @Transactional
    fun execute(
        eventType: NotificationEventType,
        channel: NotificationChannel,
        subjectTemplate: String?,
        bodyTemplate: String,
    ): NotificationTemplate = repository.save(NotificationTemplate(UUID.randomUUID(), eventType, channel, subjectTemplate, bodyTemplate))
}

@ApplicationScoped
class ListTemplatesUseCase(
    private val repository: TemplateRepository,
) {
    fun execute(): List<NotificationTemplate> = repository.list()
}
