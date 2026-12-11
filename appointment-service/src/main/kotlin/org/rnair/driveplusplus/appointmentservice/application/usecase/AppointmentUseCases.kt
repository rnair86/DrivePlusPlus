package org.rnair.driveplusplus.appointmentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentNotFoundException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InstructorUnavailableException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAppointmentIntervalException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

data class AppointmentCreatedPayload(
    val appointmentId: UUID,
    val studentId: UUID,
    val instructorId: UUID,
    val startAt: Instant,
)

internal fun requireValidInterval(
    startAt: Instant,
    endAt: Instant,
) {
    if (!endAt.isAfter(startAt)) throw InvalidAppointmentIntervalException(startAt, endAt)
}

internal fun requireInstructorAvailable(
    availabilityRepository: AvailabilityRepository,
    schoolTimeZone: ZoneId,
    instructorId: UUID,
    startAt: Instant,
    endAt: Instant,
) {
    val slots = availabilityRepository.findForInstructor(instructorId)
    if (!isCovered(slots, schoolTimeZone, startAt, endAt)) {
        throw InstructorUnavailableException(instructorId, startAt, endAt)
    }
}

private const val NANOS_PER_DAY: Long = 86_400_000_000_000L

// Availability is recorded as school-zone wall-clock times, so coverage is
// checked per local day: split the interval at local midnights and require
// each day's segment to fit that weekday's slot union (adjacent slots merge,
// so cover must be continuous). A slot ending at LocalTime.MAX means "until
// midnight". DST gaps/repeats follow wall-clock comparison in the zone.
internal fun isCovered(
    slots: List<AvailabilitySlot>,
    schoolTimeZone: ZoneId,
    startAt: Instant,
    endAt: Instant,
): Boolean {
    var cursor = startAt
    while (cursor.isBefore(endAt)) {
        val cursorZoned = cursor.atZone(schoolTimeZone)
        val nextMidnight =
            cursorZoned
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(schoolTimeZone)
                .toInstant()
        val segmentEnd = minOf(endAt, nextMidnight)
        val fromNanos = cursorZoned.toLocalTime().toNanoOfDay()
        val toNanos =
            if (segmentEnd == nextMidnight) {
                NANOS_PER_DAY
            } else {
                segmentEnd.atZone(schoolTimeZone).toLocalTime().toNanoOfDay()
            }
        if (toNanos < fromNanos) return false
        if (!segmentCovered(slots, cursorZoned.dayOfWeek, fromNanos, toNanos)) return false
        cursor = segmentEnd
    }
    return true
}

private fun segmentCovered(
    slots: List<AvailabilitySlot>,
    dayOfWeek: java.time.DayOfWeek,
    fromNanos: Long,
    toNanos: Long,
): Boolean {
    val daySlots =
        slots
            .filter { it.dayOfWeek == dayOfWeek }
            .map { slot ->
                slot.startTime.toNanoOfDay() to slotEndNanos(slot.endTime)
            }.sortedBy { it.first }
    var coveredUntil = fromNanos
    for ((slotStart, slotEnd) in daySlots) {
        if (slotStart > coveredUntil) break
        if (slotEnd > coveredUntil) coveredUntil = slotEnd
        if (coveredUntil >= toNanos) return true
    }
    return coveredUntil >= toNanos
}

private fun slotEndNanos(endTime: LocalTime): Long = if (endTime == LocalTime.MAX) NANOS_PER_DAY else endTime.toNanoOfDay()

@ApplicationScoped
class BookAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
    private val availabilityRepository: AvailabilityRepository,
    private val schoolTimeZone: ZoneId,
) {
    @Transactional
    fun execute(
        studentId: UUID,
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        pickupLocation: String?,
    ): Appointment {
        requireValidInterval(startAt, endAt)
        requireInstructorAvailable(availabilityRepository, schoolTimeZone, instructorId, startAt, endAt)
        if (appointmentRepository.overlapsExisting(instructorId, startAt, endAt)) throw SlotConflictException(instructorId)
        val appointment =
            appointmentRepository.save(
                Appointment(
                    AppointmentId(UUID.randomUUID()),
                    studentId,
                    instructorId,
                    null,
                    startAt,
                    endAt,
                    pickupLocation,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "appointment.created",
                source = "appointment-service",
                payload = AppointmentCreatedPayload(appointment.id.value, studentId, instructorId, startAt),
            ),
        )
        return appointment
    }
}

@ApplicationScoped
class RescheduleAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
    private val availabilityRepository: AvailabilityRepository,
    private val schoolTimeZone: ZoneId,
) {
    @Transactional
    fun execute(
        id: AppointmentId,
        newStart: Instant,
        newEnd: Instant,
    ): Appointment {
        requireValidInterval(newStart, newEnd)
        val existing = appointmentRepository.findByAppointmentId(id) ?: throw AppointmentNotFoundException(id)
        requireInstructorAvailable(availabilityRepository, schoolTimeZone, existing.instructorId, newStart, newEnd)
        if (appointmentRepository.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id)) {
            throw SlotConflictException(existing.instructorId)
        }
        val updated =
            appointmentRepository.save(
                existing.copy(startAt = newStart, endAt = newEnd, status = AppointmentStatus.RESCHEDULED),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "appointment.rescheduled",
                source = "appointment-service",
                payload = mapOf("appointmentId" to id.value, "oldStart" to existing.startAt, "newStart" to newStart),
            ),
        )
        return updated
    }
}

@ApplicationScoped
class CancelAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
) {
    @Transactional
    fun execute(id: AppointmentId) {
        val existing = appointmentRepository.findByAppointmentId(id) ?: throw AppointmentNotFoundException(id)
        appointmentRepository.updateStatus(id, AppointmentStatus.CANCELLED)
        eventPublisher.publish(
            EventEnvelope(
                eventType = "appointment.cancelled",
                source = "appointment-service",
                payload = mapOf("appointmentId" to id.value, "studentId" to existing.studentId),
            ),
        )
    }
}

@ApplicationScoped
class CompleteAppointmentUseCase(
    private val repo: AppointmentRepository,
) {
    @Transactional
    fun execute(id: AppointmentId) {
        repo.updateStatus(id, AppointmentStatus.COMPLETED)
    }
}

@ApplicationScoped
class GetAppointmentUseCase(
    private val repo: AppointmentRepository,
) {
    fun execute(id: AppointmentId): Appointment = repo.findByAppointmentId(id) ?: throw AppointmentNotFoundException(id)
}

@ApplicationScoped
class ListAppointmentsUseCase(
    private val repo: AppointmentRepository,
) {
    fun execute(
        studentId: UUID?,
        instructorId: UUID?,
        from: Instant?,
        to: Instant?,
    ) = repo.list(studentId, instructorId, from, to)
}
