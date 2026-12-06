package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdatePreferenceCacheUseCase
import java.util.UUID

@QuarkusTest
class PreferenceUpdatedEnvelopeJsonTest {
    @Inject
    lateinit var mapper: ObjectMapper

    @Test
    fun aLegacyPayloadWithoutARevisionIsForwardedAsRevisionZero() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.randomUUID()
        every { update.execute(any(), any(), any(), any(), any()) } returns true

        PreferenceUpdatedListener(update).onMessage(parse(userId, revisionField = ""))

        verify(exactly = 1) {
            update.execute(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, true, 0)
        }
    }

    @Test
    fun aRevisionedPayloadCarriesItsRevision() {
        assertEquals(7L, parse(UUID.randomUUID(), revisionField = ",\"revision\":7").payload.revision)
    }

    private fun parse(
        userId: UUID,
        revisionField: String,
    ) = mapper.readValue(
        """
        {"eventId":"${UUID.randomUUID()}","eventType":"preference.updated","occurredAt":"2026-10-22T12:00:00Z",
         "version":"1.0","source":"notification-preference-service",
         "payload":{"userId":"$userId","eventType":"PAYMENT_DUE","channel":"EMAIL","enabled":true$revisionField}}
        """.trimIndent(),
        PreferenceUpdatedEnvelope::class.java,
    )
}
