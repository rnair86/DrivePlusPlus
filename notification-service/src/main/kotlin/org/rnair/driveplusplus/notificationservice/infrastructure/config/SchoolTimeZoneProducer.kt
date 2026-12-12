package org.rnair.driveplusplus.notificationservice.infrastructure.config

import io.quarkus.runtime.Startup
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import jakarta.inject.Singleton
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.ZoneId

// Eager (@Startup) so a missing or invalid school.time-zone fails deployment
// at startup instead of failing the first deferred delivery at runtime.
@Startup
@ApplicationScoped
class SchoolTimeZoneProducer(
    @ConfigProperty(name = "school.time-zone") zone: String,
) {
    // ZoneId.of also accepts fixed offsets such as "+05:00", which have no DST rules; require an IANA id.
    init {
        require(zone in ZoneId.getAvailableZoneIds()) { "school.time-zone must be an IANA zone id, was: $zone" }
    }

    private val zoneId: ZoneId = ZoneId.of(zone)

    @Produces
    @Singleton
    fun schoolTimeZone(): ZoneId = zoneId
}
