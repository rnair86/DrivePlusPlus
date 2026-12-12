package org.rnair.driveplusplus.notificationpreferenceservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import java.time.LocalTime
import java.util.UUID

data class PreferenceUpdatedPayload(
    val userId: UUID,
    val eventType: String,
    val channel: String,
    val enabled: Boolean,
    val revision: Long,
    val quietHoursStart: LocalTime? = null,
    val quietHoursEnd: LocalTime? = null,
)

@ApplicationScoped
class UpsertPreferencesUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) {
    @Transactional
    fun execute(
        userId: UUID,
        preferences: List<NotificationPreference>,
    ): List<NotificationPreference> {
        val indexed = preferences.mapIndexed { index, preference -> index to preference.copy(userId = userId) }
        // Lock rows in key order. Equal keys keep their request order so a repeated entry still applies after the earlier one.
        val saved =
            indexed
                .sortedWith(compareBy({ it.second.eventType.name }, { it.second.channel.name }, { it.first }))
                .map { (index, preference) ->
                    val stored = repository.upsert(preference)
                    publish(stored)
                    index to stored
                }
        return saved.sortedBy { it.first }.map { it.second }
    }

    private fun publish(saved: NotificationPreference) {
        eventPublisher.publish(
            EventEnvelope(
                eventType = "preference.updated",
                source = "notification-preference-service",
                payload = saved.toPayload(),
            ),
        )
    }
}

internal fun NotificationPreference.toPayload() =
    PreferenceUpdatedPayload(userId, eventType.name, channel.name, enabled, revision, quietHoursStart, quietHoursEnd)

@ApplicationScoped
class PublishPreferenceSnapshotUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) {
    /**
     * Republishes every stored preference with its current revision so consumers can rebuild their cache
     * from the authoritative records. Consumers ignore revisions they already hold, so repeating it is safe.
     */
    @Transactional
    fun execute(): Int {
        val all = repository.findAllPreferences()
        all.forEach {
            eventPublisher.publish(
                EventEnvelope(eventType = "preference.updated", source = "notification-preference-service", payload = it.toPayload()),
            )
        }
        return all.size
    }
}

@ApplicationScoped
class GetPreferenceMatrixUseCase(
    private val repository: NotificationPreferenceRepository,
) {
    fun execute(userId: UUID): List<NotificationPreference> = repository.findAllForUser(userId)
}

@ApplicationScoped
class TogglePreferenceUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) {
    @Transactional
    fun execute(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference {
        val saved = repository.setEnabled(userId, eventType, channel, enabled)
        eventPublisher.publish(
            EventEnvelope(
                eventType = "preference.updated",
                source = "notification-preference-service",
                payload = saved.toPayload(),
            ),
        )
        return saved
    }
}

@ApplicationScoped
class SeedDefaultPreferencesUseCase(
    private val repository: NotificationPreferenceRepository,
) {
    @Transactional
    fun execute(
        userId: UUID,
        role: String,
    ) {
        val events = if (role == "STUDENT") studentEvents else instructorEvents
        events.forEach { eventType ->
            repository.insertIfAbsent(
                NotificationPreference(
                    userId = userId,
                    eventType = eventType,
                    channel = NotificationChannel.EMAIL,
                    enabled = true,
                ),
            )
        }
    }

    private val studentEvents =
        listOf(
            NotificationEventType.APPOINTMENT_CREATED,
            NotificationEventType.APPOINTMENT_REMINDER,
            NotificationEventType.TEST_SCHEDULED,
            NotificationEventType.TEST_REMINDER,
            NotificationEventType.TEST_RESULT_PUBLISHED,
            NotificationEventType.PAYMENT_DUE,
            NotificationEventType.PAYMENT_OVERDUE,
        )

    private val instructorEvents =
        listOf(
            NotificationEventType.APPOINTMENT_CREATED,
            NotificationEventType.CLASS_SESSION_SCHEDULED,
        )
}
