package org.rnair.driveplusplus.notificationservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDomainEvent
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDomainEventUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdatePreferenceCache
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdatePreferenceCacheUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdateTemplate
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdateTemplateUseCase
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.models.Recipient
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

@ApplicationScoped
class ProcessDomainEventAdapter(
    preferenceCacheRepository: PreferenceCacheRepository,
    templateRepository: TemplateRepository,
    notificationLogRepository: NotificationLogRepository,
    notificationSender: NotificationSender,
    eventPublisher: DomainEventPublisher,
    recipientEmailLookup: RecipientEmailLookup,
    @ConfigProperty(name = "dpp.notification.dedup-window", defaultValue = "PT24H") dedupWindow: Duration,
    schoolZone: ZoneId,
) : ProcessDomainEvent {
    private val delegate =
        ProcessDomainEventUseCase(
            preferenceCacheRepository,
            templateRepository,
            notificationLogRepository,
            notificationSender,
            eventPublisher,
            recipientEmailLookup,
            dedupWindow,
            schoolZone,
        )

    @Transactional
    override fun execute(
        sourceEventId: UUID,
        eventType: NotificationEventType,
        recipients: List<Recipient>,
        templateValues: Map<String, String>,
        relevantUntil: Instant?,
        appointmentId: UUID?,
        testId: UUID?,
        sourceOccurredAt: Instant?,
        now: Instant,
    ) = delegate.execute(
        sourceEventId,
        eventType,
        recipients,
        templateValues,
        relevantUntil,
        appointmentId,
        testId,
        sourceOccurredAt,
        now,
    )

    @Transactional
    override fun expireDeferredAppointmentReminder(
        appointmentId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) = delegate.expireDeferredAppointmentReminder(appointmentId, scheduledStart, supersededAt, supersededReminderEventId)

    @Transactional
    override fun expireDeferredTestReminder(
        testId: UUID,
        scheduledStart: Instant,
        supersededAt: Instant,
        supersededReminderEventId: UUID?,
    ) = delegate.expireDeferredTestReminder(testId, scheduledStart, supersededAt, supersededReminderEventId)
}

@ApplicationScoped
class UpdatePreferenceCacheAdapter(
    repository: PreferenceCacheRepository,
) : UpdatePreferenceCache {
    private val delegate = UpdatePreferenceCacheUseCase(repository)

    @Transactional
    override fun execute(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
        revision: Long,
        quietHoursStart: LocalTime?,
        quietHoursEnd: LocalTime?,
        quietHoursSpecified: Boolean,
    ): Boolean = delegate.execute(userId, eventType, channel, enabled, revision, quietHoursStart, quietHoursEnd, quietHoursSpecified)
}

@ApplicationScoped
class UpdateTemplateAdapter(
    repository: TemplateRepository,
) : UpdateTemplate {
    private val delegate = UpdateTemplateUseCase(repository)

    @Transactional
    override fun execute(
        eventType: NotificationEventType,
        channel: NotificationChannel,
        subjectTemplate: String?,
        bodyTemplate: String,
    ): NotificationTemplate = delegate.execute(eventType, channel, subjectTemplate, bodyTemplate)
}
