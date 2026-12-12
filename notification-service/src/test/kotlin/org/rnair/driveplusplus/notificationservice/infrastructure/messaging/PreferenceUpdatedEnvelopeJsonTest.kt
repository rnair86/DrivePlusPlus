package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.test.junit.QuarkusTest
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdatePreferenceCacheUseCase
import java.time.LocalTime
import java.util.UUID

@QuarkusTest
class PreferenceUpdatedEnvelopeJsonTest {
    @Inject
    lateinit var mapper: ObjectMapper

    @Test
    fun aLegacyPayloadWithoutARevisionIsForwardedAsRevisionZero() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.randomUUID()
        every { update.execute(any(), any(), any(), any(), any(), any(), any(), any()) } returns true

        PreferenceUpdatedListener(update).onMessage(parse(userId, revisionField = ""))

        verify(exactly = 1) {
            update.execute(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, true, 0, null, null, false)
        }
    }

    @Test
    fun aLegacyJsonPayloadWithoutQuietHoursDoesNotSpecifyThem() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.randomUUID()
        every { update.execute(any(), any(), any(), any(), any(), any(), any(), any()) } returns true

        PreferenceUpdatedListener(update).onMessage(JsonObject(json(userId, ",\"revision\":7")))

        verify(exactly = 1) {
            update.execute(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, true, 7, null, null, false)
        }
    }

    @Test
    fun explicitNullQuietHoursAreForwardedAsSpecified() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.randomUUID()
        every { update.execute(any(), any(), any(), any(), any(), any(), any(), any()) } returns true

        PreferenceUpdatedListener(update).onMessage(
            JsonObject(json(userId, ",\"revision\":8,\"quietHoursStart\":null,\"quietHoursEnd\":null")),
        )

        verify(exactly = 1) {
            update.execute(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, true, 8, null, null, true)
        }
    }

    @Test
    fun presentQuietHoursAreForwardedWithBothEndpoints() {
        val update = mockk<UpdatePreferenceCacheUseCase>()
        val userId = UUID.randomUUID()
        every { update.execute(any(), any(), any(), any(), any(), any(), any(), any()) } returns true

        PreferenceUpdatedListener(update).onMessage(
            JsonObject(json(userId, ",\"revision\":9,\"quietHoursStart\":\"22:00:00\",\"quietHoursEnd\":\"07:00:00\"")),
        )

        verify(exactly = 1) {
            update.execute(
                userId,
                NotificationEventType.PAYMENT_DUE,
                NotificationChannel.EMAIL,
                true,
                9,
                LocalTime.of(22, 0),
                LocalTime.of(7, 0),
                true,
            )
        }
    }

    @Test
    fun aRevisionedPayloadCarriesItsRevision() {
        assertEquals(7L, parse(UUID.randomUUID(), revisionField = ",\"revision\":7").payload.revision)
    }

    private fun parse(
        userId: UUID,
        revisionField: String,
    ) = mapper.readValue(json(userId, revisionField), PreferenceUpdatedEnvelope::class.java)

    private fun json(
        userId: UUID,
        extraFields: String,
    ) =
        """
        {"eventId":"${UUID.randomUUID()}","eventType":"preference.updated","occurredAt":"2026-10-22T12:00:00Z",
         "version":"1.0","source":"notification-preference-service",
         "payload":{"userId":"$userId","eventType":"PAYMENT_DUE","channel":"EMAIL","enabled":true$extraFields}}
        """.trimIndent()
}
