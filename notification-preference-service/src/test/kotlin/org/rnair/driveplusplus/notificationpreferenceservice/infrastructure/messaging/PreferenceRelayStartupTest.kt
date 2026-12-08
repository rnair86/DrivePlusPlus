package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.web.api.DisposableExchangeResource
import org.rnair.driveplusplus.notificationpreferenceservice.web.api.PreferenceEventProbe
import java.util.UUID

class RelayEnabledProfile : QuarkusTestProfile {
    override fun getConfigOverrides() = mapOf("dpp.outbox.relay.enabled" to "true")

    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(DisposableExchangeResource::class.java))
}

@QuarkusTest
@TestProfile(RelayEnabledProfile::class)
class PreferenceRelayStartupTest {
    @Inject
    lateinit var toggle: TogglePreferenceUseCase

    @Test
    fun anEnabledRelayDeliversACommittedChangeWithoutAnyOtherCall() {
        val user = UUID.randomUUID()
        PreferenceEventProbe().use { probe ->
            toggle.execute(user, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, false)

            assertEquals(listOf("preference.updated" to user), probe.receive(expected = 1))
        }
    }
}
