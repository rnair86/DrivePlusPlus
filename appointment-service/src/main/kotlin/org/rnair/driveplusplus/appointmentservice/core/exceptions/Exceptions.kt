package org.rnair.driveplusplus.appointmentservice.core.exceptions

import com.rnair.drivingplusplus.commons.error.ConflictException
import com.rnair.drivingplusplus.commons.error.NotFoundException
import com.rnair.drivingplusplus.commons.error.ValidationException
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import java.time.Instant
import java.util.UUID

class AppointmentNotFoundException(
    id: AppointmentId,
) : NotFoundException("Appointment not found: ${id.value}")

class AppointmentFinalStateException(
    id: AppointmentId,
    status: AppointmentStatus,
) : ConflictException("Appointment ${id.value} is $status")

class SlotConflictException(
    instructorId: UUID,
) : ConflictException("Instructor $instructorId already booked for that time")

class InvalidAppointmentIntervalException(
    startAt: Instant,
    endAt: Instant,
) : ValidationException("Appointment end $endAt must be after start $startAt")
