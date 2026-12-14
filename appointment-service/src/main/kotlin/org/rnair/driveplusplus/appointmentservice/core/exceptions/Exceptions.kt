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

class PrematureCompletionException(
    id: AppointmentId,
    endAt: Instant,
) : ConflictException("Appointment ${id.value} cannot be completed before its scheduled end $endAt")

class SlotConflictException(
    instructorId: UUID,
) : ConflictException("Instructor $instructorId already booked for that time")

class InvalidAppointmentIntervalException(
    startAt: Instant,
    endAt: Instant,
) : ValidationException("Appointment end $endAt must be after start $startAt")

class InstructorUnavailableException(
    instructorId: UUID,
    startAt: Instant,
    endAt: Instant,
) : ConflictException("Instructor $instructorId is not available between $startAt and $endAt")

class InvalidAvailabilityIntervalException(
    startTime: java.time.LocalTime,
    endTime: java.time.LocalTime,
) : ValidationException("Availability end $endTime must be after start $startTime")
