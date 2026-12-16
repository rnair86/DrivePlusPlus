package org.rnair.driveplusplus.appointmentservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.appointmentservice.application.usecase.FindDueReminderAppointments
import org.rnair.driveplusplus.appointmentservice.application.usecase.FindDueReminderAppointmentsUseCase
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository

@ApplicationScoped
class FindDueReminderAppointmentsAdapter(
    appointmentRepository: AppointmentRepository,
    eventPublisher: DomainEventPublisher,
) : FindDueReminderAppointments {
    private val delegate = FindDueReminderAppointmentsUseCase(appointmentRepository, eventPublisher)

    @Transactional
    override fun execute() = delegate.execute()
}
