package org.rnair.driveplusplus.appointmentservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.appointmentservice.application.usecase.BookAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.BookAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CompleteAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.CompleteAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointment
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

@ApplicationScoped
class BookAppointmentAdapter(
    appointmentRepository: AppointmentRepository,
    eventPublisher: DomainEventPublisher,
    availabilityRepository: AvailabilityRepository,
    schoolTimeZone: ZoneId,
) : BookAppointment {
    private val delegate =
        BookAppointmentUseCase(appointmentRepository, eventPublisher, availabilityRepository, schoolTimeZone)

    @Transactional
    override fun execute(
        studentId: UUID,
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        pickupLocation: String?,
    ): Appointment = delegate.execute(studentId, instructorId, startAt, endAt, pickupLocation)
}

@ApplicationScoped
class RescheduleAppointmentAdapter(
    appointmentRepository: AppointmentRepository,
    eventPublisher: DomainEventPublisher,
    availabilityRepository: AvailabilityRepository,
    schoolTimeZone: ZoneId,
) : RescheduleAppointment {
    private val delegate =
        RescheduleAppointmentUseCase(appointmentRepository, eventPublisher, availabilityRepository, schoolTimeZone)

    @Transactional
    override fun execute(
        id: AppointmentId,
        newStart: Instant,
        newEnd: Instant,
    ): Appointment = delegate.execute(id, newStart, newEnd)
}

@ApplicationScoped
class CancelAppointmentAdapter(
    appointmentRepository: AppointmentRepository,
    eventPublisher: DomainEventPublisher,
) : CancelAppointment {
    private val delegate = CancelAppointmentUseCase(appointmentRepository, eventPublisher)

    @Transactional
    override fun execute(id: AppointmentId) = delegate.execute(id)
}

@ApplicationScoped
class CompleteAppointmentAdapter(
    appointmentRepository: AppointmentRepository,
    clock: Clock,
) : CompleteAppointment {
    private val delegate = CompleteAppointmentUseCase(appointmentRepository, clock)

    @Transactional
    override fun execute(id: AppointmentId) = delegate.execute(id)
}
