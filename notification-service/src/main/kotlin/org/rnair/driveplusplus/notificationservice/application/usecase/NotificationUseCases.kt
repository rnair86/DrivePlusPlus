package org.rnair.driveplusplus.notificationservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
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
import java.util.UUID

data class NotificationOutcomePayload(
    val userId: UUID,
    val eventType: String,
    val channel: String,
    val providerMessageId: String?,
    val error: String?,
)

class RecipientLookupUnavailable : RuntimeException()

class ProviderDeliveryUnavailable(
    message: String? = null,
) : RuntimeException(message)

@ApplicationScoped
class ProcessDomainEventUseCase(
    private val preferenceCacheRepository: PreferenceCacheRepository,
    private val templateRepository: TemplateRepository,
    private val notificationLogRepository: NotificationLogRepository,
    private val notificationSender: NotificationSender,
    private val eventPublisher: DomainEventPublisher,
    private val recipientEmailLookup: RecipientEmailLookup,
    @param:ConfigProperty(name = "dpp.notification.dedup-window", defaultValue = "PT24H")
    private val dedupWindow: Duration,
) {
    @Transactional
    fun execute(
        sourceEventId: UUID,
        eventType: NotificationEventType,
        recipients: List<Recipient>,
        templateValues: Map<String, String> = emptyMap(),
    ) {
        val channel = NotificationChannel.EMAIL
        val ready = mutableListOf<ReadyDelivery>()
        recipients.forEach { recipient ->
            if (!preferenceCacheRepository.isEnabled(recipient.userId, eventType, channel)) {
                val claimed = claim(recipient, sourceEventId, eventType, channel)
                if (claimed is DeliveryClaim.Ready) {
                    owned(claimed.entry) { ClaimOutcome(DeliveryStatus.SUPPRESSED_BY_PREFERENCE, null, null) }
                }
                return@forEach
            }
            val template = templateRepository.find(eventType, channel) ?: return@forEach
            val lookedUp = recipientEmailLookup.lookup(recipient.userId)
            if (lookedUp is EmailLookup.Unavailable) throw RecipientLookupUnavailable()
            ready += ReadyDelivery(recipient, template, lookedUp)
        }
        ready.forEach { delivery ->
            val claim = claim(delivery.recipient, sourceEventId, eventType, channel)
            if (claim !is DeliveryClaim.Ready) return@forEach
            owned(claim.entry) { ownedEntry ->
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
                                throw ProviderDeliveryUnavailable(result.error)
                            }
                            val status = if (result.success) DeliveryStatus.SENT else DeliveryStatus.FAILED
                            ClaimOutcome(status, result.providerMessageId, result.error)
                        }
                    }

                    EmailLookup.Missing -> {
                        ClaimOutcome(DeliveryStatus.FAILED, null, ADDRESS_UNAVAILABLE)
                    }

                    EmailLookup.Rejected -> {
                        ClaimOutcome(DeliveryStatus.FAILED, null, LOOKUP_REJECTED)
                    }

                    EmailLookup.Unavailable -> {
                        throw RecipientLookupUnavailable()
                    }
                }
            }
        }
    }

    private fun owned(
        claimed: NotificationLogEntry,
        action: (NotificationLogEntry) -> ClaimOutcome,
    ) {
        val outcome =
            notificationLogRepository.withOwnedClaim(claimed.id, Instant.now(), dedupWindow, action) ?: return
        if (outcome.status == DeliveryStatus.SUPPRESSED_BY_PREFERENCE) return
        eventPublisher.publish(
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

    private fun claim(
        recipient: Recipient,
        sourceEventId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): DeliveryClaim {
        val now = Instant.now()
        return notificationLogRepository.beginClaim(
            logEntry(recipient, sourceEventId, eventType, channel, DeliveryStatus.CLAIMED, null, null, UUID.randomUUID(), now),
            now,
        )
    }

    private data class ReadyDelivery(
        val recipient: Recipient,
        val template: NotificationTemplate,
        val lookup: EmailLookup,
    )

    companion object {
        const val ADDRESS_UNAVAILABLE = "recipient address unavailable"
        const val LOOKUP_REJECTED = "recipient lookup rejected"

        private fun isUsableEmail(email: String): Boolean {
            if (email.isEmpty() || email.any { it.isWhitespace() || it.isISOControl() }) return false
            val at = email.indexOf('@')
            if (at <= 0 || at != email.lastIndexOf('@')) return false
            val domain = email.substring(at + 1)
            return domain.contains('.') && !domain.startsWith('.') && !domain.endsWith('.') && !domain.contains("..")
        }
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
    )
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
    ) =
        repository.upsert(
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
