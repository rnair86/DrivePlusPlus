package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.PublishPreferenceSnapshot
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.PublishPreferenceSnapshotUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.SeedDefaultPreferences
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.SeedDefaultPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreference
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferences
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import java.util.UUID

@ApplicationScoped
class UpsertPreferencesAdapter(
    repository: NotificationPreferenceRepository,
    eventPublisher: DomainEventPublisher,
) : UpsertPreferences {
    private val delegate = UpsertPreferencesUseCase(repository, eventPublisher)

    @Transactional
    override fun execute(
        userId: UUID,
        preferences: List<NotificationPreference>,
    ) = delegate.execute(userId, preferences)
}

@ApplicationScoped
class TogglePreferenceAdapter(
    repository: NotificationPreferenceRepository,
    eventPublisher: DomainEventPublisher,
) : TogglePreference {
    private val delegate = TogglePreferenceUseCase(repository, eventPublisher)

    @Transactional
    override fun execute(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ) = delegate.execute(userId, eventType, channel, enabled)
}

@ApplicationScoped
class PublishPreferenceSnapshotAdapter(
    repository: NotificationPreferenceRepository,
    eventPublisher: DomainEventPublisher,
) : PublishPreferenceSnapshot {
    private val delegate = PublishPreferenceSnapshotUseCase(repository, eventPublisher)

    @Transactional
    override fun execute() = delegate.execute()
}

@ApplicationScoped
class SeedDefaultPreferencesAdapter(
    repository: NotificationPreferenceRepository,
) : SeedDefaultPreferences {
    private val delegate = SeedDefaultPreferencesUseCase(repository)

    @Transactional
    override fun execute(
        userId: UUID,
        role: String,
    ) = delegate.execute(userId, role)
}
