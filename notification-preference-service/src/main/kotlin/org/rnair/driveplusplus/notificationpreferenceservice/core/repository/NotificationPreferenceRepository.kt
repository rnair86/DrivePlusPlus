package org.rnair.driveplusplus.notificationpreferenceservice.core.repository

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import java.util.UUID

interface NotificationPreferenceRepository {
    /** Stores the preference and advances its revision in one statement. Returns the stored row. */
    fun upsert(preference: NotificationPreference): NotificationPreference

    /** Sets only `enabled`, keeping stored quiet hours, and advances the revision. Returns the stored row. */
    fun setEnabled(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ): NotificationPreference

    fun findAllPreferences(): List<NotificationPreference>

    fun insertIfAbsent(preference: NotificationPreference): Boolean

    fun findAllForUser(userId: UUID): List<NotificationPreference>

    fun findOne(
        userId: UUID,
        eventType: NotificationEventType,
        channel: NotificationChannel,
    ): NotificationPreference?
}
