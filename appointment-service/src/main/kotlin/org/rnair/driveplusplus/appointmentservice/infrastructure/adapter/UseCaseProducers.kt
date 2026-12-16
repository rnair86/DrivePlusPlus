package org.rnair.driveplusplus.appointmentservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAvailableSlotsUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.ListAppointmentsUseCase
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun getAppointmentUseCase(repo: AppointmentRepository) = GetAppointmentUseCase(repo)

    @Produces
    fun listAppointmentsUseCase(repo: AppointmentRepository) = ListAppointmentsUseCase(repo)

    @Produces
    fun getAvailableSlotsUseCase(repo: AvailabilityRepository) = GetAvailableSlotsUseCase(repo)
}
