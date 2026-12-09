package org.rnair.driveplusplus.notificationservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.PreferenceCacheEntry
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import java.time.Instant
import java.util.UUID

data class NotificationOutcomePayload(
    val userId: UUID,
    val eventType: String,
    val channel: String,
    val providerMessageId: String?,
    val error: String?,
)

class RecipientLookupUnavailable : RuntimeException()

@ApplicationScoped
class ProcessDomainEventUseCase(
    private val preferenceCacheRepository: PreferenceCacheRepository,
    private val templateRepository: TemplateRepository,
    private val notificationLogRepository: NotificationLogRepository,
    private val notificationSender: NotificationSender,
    private val eventPublisher: DomainEventPublisher,
    private val recipientEmailLookup: RecipientEmailLookup,
) {
    @Transactional
    fun execute(
        sourceEventId: UUID,
        eventType: NotificationEventType,
        recipients: List<Recipient>,
    ) {
        val channel = NotificationChannel.EMAIL
        val ready = mutableListOf<ReadyDelivery>()
        recipients.forEach { recipient ->
            if (notificationLogRepository.existsFor(sourceEventId, recipient.userId, channel)) return@forEach
            if (!preferenceCacheRepository.isEnabled(recipient.userId, eventType, channel)) {
                notificationLogRepository.save(
                    logEntry(recipient, sourceEventId, eventType, channel, DeliveryStatus.SUPPRESSED_BY_PREFERENCE, null, null),
                )
                return@forEach
            }
            val template = templateRepository.find(eventType, channel) ?: return@forEach
            val lookedUp = recipientEmailLookup.lookup(recipient.userId)
            if (lookedUp is EmailLookup.Unavailable) throw RecipientLookupUnavailable()
            ready += ReadyDelivery(recipient, template, lookedUp)
        }
        ready.forEach { delivery ->
            val email =
                when (val lookedUp = delivery.lookup) {
                    is EmailLookup.Found -> {
                        lookedUp.email
                    }

                    EmailLookup.Missing -> {
                        record(
                            delivery.recipient,
                            sourceEventId,
                            eventType,
                            channel,
                            DeliveryStatus.FAILED,
                            null,
                            ADDRESS_UNAVAILABLE,
                        )
                        return@forEach
                    }

                    EmailLookup.Rejected -> {
                        record(
                            delivery.recipient,
                            sourceEventId,
                            eventType,
                            channel,
                            DeliveryStatus.FAILED,
                            null,
                            LOOKUP_REJECTED,
                        )
                        return@forEach
                    }

                    EmailLookup.Unavailable -> {
                        throw RecipientLookupUnavailable()
                    }
                }
            val addressed = delivery.recipient.copy(address = email)
            val result =
                notificationSender.send(
                    channel,
                    addressed.address,
                    delivery.template.subjectTemplate,
                    delivery.template.render(addressed),
                )
            val status = if (result.success) DeliveryStatus.SENT else DeliveryStatus.FAILED
            record(delivery.recipient, sourceEventId, eventType, channel, status, result.providerMessageId, result.error)
        }
    }

    private data class ReadyDelivery(
        val recipient: Recipient,
        val template: NotificationTemplate,
        val lookup: EmailLookup,
    )

    companion object {
        const val ADDRESS_UNAVAILABLE = "recipient address unavailable"
        const val LOOKUP_REJECTED = "recipient lookup rejected"
    }

    private fun record(
        recipient: Recipient,
        sourceEventId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        status: DeliveryStatus,
        providerMessageId: String?,
        errorMessage: String?,
    ) {
        notificationLogRepository.save(
            logEntry(recipient, sourceEventId, eventType, channel, status, providerMessageId, errorMessage),
        )
        if (status == DeliveryStatus.SUPPRESSED_BY_PREFERENCE) return
        eventPublisher.publish(
            EventEnvelope(
                eventType = if (status == DeliveryStatus.SENT) "notification.sent" else "notification.failed",
                source = "notification-service",
                payload =
                    NotificationOutcomePayload(
                        recipient.userId,
                        eventType.name,
                        channel.name,
                        providerMessageId,
                        errorMessage,
                    ),
            ),
        )
    }

    private fun logEntry(
        recipient: Recipient,
        sourceEventId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        status: DeliveryStatus,
        providerMessageId: String?,
        errorMessage: String?,
    ) = NotificationLogEntry(
        id = UUID.randomUUID(),
        userId = recipient.userId,
        sourceEventId = sourceEventId,
        eventType = eventType,
        channel = channel,
        status = status,
        providerMessageId = providerMessageId,
        sentAt = Instant.now(),
        errorMessage = errorMessage,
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
    ) = repository.upsert(PreferenceCacheEntry(userId, eventType, channel, enabled, revision))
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
