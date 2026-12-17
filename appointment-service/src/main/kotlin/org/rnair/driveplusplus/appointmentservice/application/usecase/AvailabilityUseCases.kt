package org.rnair.driveplusplus.appointmentservice.application.usecase

import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAvailabilityIntervalException
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlotId
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID

interface DefineAvailability {
    fun execute(
        instructorId: UUID,
        dayOfWeek: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ): AvailabilitySlot
}

class DefineAvailabilityUseCase(
    private val repo: AvailabilityRepository,
) : DefineAvailability {
    override fun execute(
        instructorId: UUID,
        dayOfWeek: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ): AvailabilitySlot {
        // An end of exactly midnight means 24:00 (until midnight), matching how
        // PostgreSQL TIME stores 23:59:59.999999999.
        if (!end.isAfter(start) && !(end == LocalTime.MIDNIGHT && start != LocalTime.MIDNIGHT)) {
            throw InvalidAvailabilityIntervalException(start, end)
        }
        return repo.save(AvailabilitySlot(AvailabilitySlotId(UUID.randomUUID()), instructorId, dayOfWeek, start, end))
    }
}

class GetAvailableSlotsUseCase(
    private val repo: AvailabilityRepository,
) {
    fun execute(instructorId: UUID): List<AvailabilitySlot> = repo.findForInstructor(instructorId)
}
