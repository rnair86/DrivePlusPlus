package org.rnair.driveplusplus.appointmentservice.infrastructure.config

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import jakarta.inject.Singleton
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.ZoneId

@ApplicationScoped
class SchoolTimeZoneProducer {
    @Produces
    @Singleton
    fun schoolTimeZone(
        @ConfigProperty(name = "school.time-zone") zone: String,
    ): ZoneId = ZoneId.of(zone)
}
