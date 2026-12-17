package org.rnair.driveplusplus.appointmentservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.appointmentservice.application.usecase.DefineAvailability
import org.rnair.driveplusplus.appointmentservice.application.usecase.DefineAvailabilityUseCase
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID

@ApplicationScoped
class DefineAvailabilityAdapter(
    availabilityRepository: AvailabilityRepository,
) : DefineAvailability {
    private val delegate = DefineAvailabilityUseCase(availabilityRepository)

    @Transactional
    override fun execute(
        instructorId: UUID,
        dayOfWeek: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ): AvailabilitySlot = delegate.execute(instructorId, dayOfWeek, start, end)
}
