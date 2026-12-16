package org.rnair.driveplusplus.notificationpreferenceservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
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

interface UpsertPreferences {
    fun execute(
        userId: UUID,
        preferences: List<NotificationPreference>,
    ): List<NotificationPreference>
}

class UpsertPreferencesUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) : UpsertPreferences {
    override fun execute(
        userId: UUID,
        preferences: List<NotificationPreference>,
    ): List<NotificationPreference> {
        val indexed = preferences.mapIndexed { index, preference -> index to preference.copy(userId = userId) }
        // Same lock order as default seeding. Equal keys keep request order so a repeated entry still applies later.
        val saved =
            indexed
                .sortedWith(
                    byPreferenceLock<Pair<Int, NotificationPreference>>({ it.second.eventType }, { it.second.channel }).thenBy { it.first },
                ).map { (index, preference) ->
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

/** Row locks for explicit batches and default seeding. Event type name, then channel name. */
internal fun <T> byPreferenceLock(
    eventType: (T) -> NotificationEventType,
    channel: (T) -> NotificationChannel,
): Comparator<T> = compareBy({ eventType(it).name }, { channel(it).name })

internal fun NotificationPreference.toPayload() =
    PreferenceUpdatedPayload(userId, eventType.name, channel.name, enabled, revision, quietHoursStart, quietHoursEnd)

interface PublishPreferenceSnapshot {
    fun execute(): Int
}

class PublishPreferenceSnapshotUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) : PublishPreferenceSnapshot {
    /**
     * Republishes every stored preference with its current revision so consumers can rebuild their cache
     * from the authoritative records. Consumers ignore revisions they already hold, so repeating it is safe.
     */
    override fun execute(): Int {
        val all = repository.findAllPreferences()
        all.forEach {
            eventPublisher.publish(
                EventEnvelope(eventType = "preference.updated", source = "notification-preference-service", payload = it.toPayload()),
            )
        }
        return all.size
    }
}

class GetPreferenceMatrixUseCase(
    private val repository: NotificationPreferenceRepository,
) {
    fun execute(userId: UUID): List<NotificationPreference> = repository.findAllForUser(userId)
}

interface TogglePreference {
    fun execute(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference
}

class TogglePreferenceUseCase(
    private val repository: NotificationPreferenceRepository,
    private val eventPublisher: DomainEventPublisher,
) : TogglePreference {
    override fun execute(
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

interface SeedDefaultPreferences {
    fun execute(
        userId: UUID,
        role: String,
    )
}

class SeedDefaultPreferencesUseCase(
    private val repository: NotificationPreferenceRepository,
) : SeedDefaultPreferences {
    override fun execute(
        userId: UUID,
        role: String,
    ) {
        val events = if (role == "STUDENT") studentEvents else instructorEvents
        events.sortedWith(byPreferenceLock({ it }, { NotificationChannel.EMAIL })).forEach { eventType ->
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
