package org.rnair.driveplusplus.notificationservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.application.usecase.GetNotificationHistoryUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.ListTemplatesUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDeferredDeliveriesUseCase
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import org.rnair.driveplusplus.notificationservice.core.repository.PreferenceCacheRepository
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import java.time.Duration
import java.time.ZoneId

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers(
    @ConfigProperty(name = "dpp.notification.dedup-window", defaultValue = "PT24H") private val dedupWindow: Duration,
    private val schoolZone: ZoneId,
) {
    @Produces
    fun processDeferredDeliveriesUseCase(
        preferenceCacheRepository: PreferenceCacheRepository,
        templateRepository: TemplateRepository,
        notificationLogRepository: NotificationLogRepository,
        notificationSender: NotificationSender,
        eventPublisher: DomainEventPublisher,
        recipientEmailLookup: RecipientEmailLookup,
    ) = ProcessDeferredDeliveriesUseCase(
        preferenceCacheRepository,
        templateRepository,
        notificationLogRepository,
        notificationSender,
        eventPublisher,
        recipientEmailLookup,
        dedupWindow,
        schoolZone,
    )

    @Produces
    fun getNotificationHistoryUseCase(repository: NotificationLogRepository) = GetNotificationHistoryUseCase(repository)

    @Produces
    fun listTemplatesUseCase(repository: TemplateRepository) = ListTemplatesUseCase(repository)
}
