package org.rnair.driveplusplus.appointmentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import java.time.Instant
import java.util.UUID

data class AppointmentReminderDuePayload(
    val appointmentId: UUID,
    val studentId: UUID,
    val instructorId: UUID,
    val startAt: Instant,
    val pickupLocation: String?,
)

interface FindDueReminderAppointments {
    fun execute()
}

class FindDueReminderAppointmentsUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
) : FindDueReminderAppointments {
    override fun execute() {
        appointmentRepository.claimDueReminders(withinHours = 24).forEach { appointment ->
            val envelope =
                EventEnvelope(
                    eventType = "appointment.reminder.due",
                    source = "appointment-service",
                    payload =
                        AppointmentReminderDuePayload(
                            appointment.id.value,
                            appointment.studentId,
                            appointment.instructorId,
                            appointment.startAt,
                            appointment.pickupLocation,
                        ),
                )
            if (appointmentRepository.recordReminderEvent(appointment.id, envelope.eventId, appointment.startAt)) {
                eventPublisher.publish(envelope)
            }
        }
    }
}
