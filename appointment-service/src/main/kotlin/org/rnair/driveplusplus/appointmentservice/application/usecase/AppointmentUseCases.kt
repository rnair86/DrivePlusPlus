package org.rnair.driveplusplus.appointmentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentFinalStateException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentNotFoundException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InstructorUnavailableException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAppointmentIntervalException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.PrematureCompletionException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.Clock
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

internal fun requireMutable(appointment: Appointment) {
    if (appointment.status in TERMINAL_STATUSES) {
        throw AppointmentFinalStateException(appointment.id, appointment.status)
    }
}

private val TERMINAL_STATUSES =
    setOf(AppointmentStatus.CANCELLED, AppointmentStatus.COMPLETED, AppointmentStatus.NO_SHOW)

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
// checked per local day on wall-clock segments: split the interval at local
// midnights and at zone-offset transitions (within one segment the offset is
// constant, so wall time advances uniformly with instant time; at a fall-back
// transition the repeated hour is checked a second time, and at a
// spring-forward jump the nonexistent hour is never checked). Each segment
// must fit that weekday's slot union (adjacent slots merge, so cover must be
// continuous). A slot whose end reads back as midnight means "until
// midnight" (PostgreSQL TIME rounds 23:59:59.999999999 up to 24:00:00).
internal fun isCovered(
    slots: List<AvailabilitySlot>,
    schoolTimeZone: ZoneId,
    startAt: Instant,
    endAt: Instant,
): Boolean {
    val rules = schoolTimeZone.rules
    var cursor = startAt
    while (cursor.isBefore(endAt)) {
        val cursorZoned = cursor.atZone(schoolTimeZone)
        val nextMidnight =
            cursorZoned
                .toLocalDate()
                .plusDays(1)
                .atStartOfDay(schoolTimeZone)
                .toInstant()
        val nextTransition = rules.nextTransition(cursor)?.instant
        var segmentEnd = minOf(endAt, nextMidnight)
        if (nextTransition != null && nextTransition.isBefore(segmentEnd)) {
            segmentEnd = nextTransition
        }
        // Exotic zones can move midnight backwards at a transition; fail fast
        // instead of looping forever on such an interval.
        require(segmentEnd.isAfter(cursor)) { "non-advancing coverage segment at $cursor in $schoolTimeZone" }
        val fromNanos = cursorZoned.toLocalTime().toNanoOfDay()
        // Wall time at segmentEnd under the offset in force during this segment
        // (just before segmentEnd). At the next local date this is midnight.
        val endLocal = segmentEnd.atOffset(rules.getOffset(segmentEnd.minusNanos(1)))
        val toNanos =
            if (endLocal.toLocalDate() != cursorZoned.toLocalDate()) {
                NANOS_PER_DAY
            } else {
                endLocal.toLocalTime().toNanoOfDay()
            }
        if (toNanos <= fromNanos) return false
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

// PostgreSQL TIME rounds 23:59:59.999999999 up to 24:00:00, which reads back
// as LocalTime.MIDNIGHT: that read-back (only) means "until midnight". An
// ordinary 23:59:59 end stays 23:59:59 and does not extend to midnight.
private fun slotEndNanos(endTime: LocalTime): Long = if (endTime == LocalTime.MIDNIGHT) NANOS_PER_DAY else endTime.toNanoOfDay()

interface BookAppointment {
    fun execute(
        studentId: UUID,
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        pickupLocation: String?,
    ): Appointment
}

class BookAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
    private val availabilityRepository: AvailabilityRepository,
    private val schoolTimeZone: ZoneId,
) : BookAppointment {
    override fun execute(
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

interface RescheduleAppointment {
    fun execute(
        id: AppointmentId,
        newStart: Instant,
        newEnd: Instant,
    ): Appointment
}

class RescheduleAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
    private val availabilityRepository: AvailabilityRepository,
    private val schoolTimeZone: ZoneId,
) : RescheduleAppointment {
    override fun execute(
        id: AppointmentId,
        newStart: Instant,
        newEnd: Instant,
    ): Appointment {
        requireValidInterval(newStart, newEnd)
        val existing = appointmentRepository.findByAppointmentIdForUpdate(id) ?: throw AppointmentNotFoundException(id)
        requireMutable(existing)
        requireInstructorAvailable(availabilityRepository, schoolTimeZone, existing.instructorId, newStart, newEnd)
        if (appointmentRepository.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id)) {
            throw SlotConflictException(existing.instructorId)
        }
        val updated =
            appointmentRepository.save(
                existing.copy(
                    startAt = newStart,
                    endAt = newEnd,
                    status = AppointmentStatus.RESCHEDULED,
                    reminderSentAt = if (existing.startAt == newStart) existing.reminderSentAt else null,
                    reminderEventId = if (existing.startAt == newStart) existing.reminderEventId else null,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "appointment.rescheduled",
                source = "appointment-service",
                payload =
                    mapOf(
                        "appointmentId" to id.value,
                        "oldStart" to existing.startAt,
                        "newStart" to newStart,
                        "supersededReminderEventId" to existing.reminderEventId,
                    ),
            ),
        )
        return updated
    }
}

interface CancelAppointment {
    fun execute(id: AppointmentId)
}

class CancelAppointmentUseCase(
    private val appointmentRepository: AppointmentRepository,
    private val eventPublisher: DomainEventPublisher,
) : CancelAppointment {
    override fun execute(id: AppointmentId) {
        val existing = appointmentRepository.findByAppointmentIdForUpdate(id) ?: throw AppointmentNotFoundException(id)
        requireMutable(existing)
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

interface CompleteAppointment {
    fun execute(id: AppointmentId)
}

class CompleteAppointmentUseCase(
    private val repo: AppointmentRepository,
    private val clock: Clock,
) : CompleteAppointment {
    override fun execute(id: AppointmentId) {
        val existing = repo.findByAppointmentIdForUpdate(id) ?: throw AppointmentNotFoundException(id)
        requireMutable(existing)
        if (clock.instant().isBefore(existing.endAt)) throw PrematureCompletionException(id, existing.endAt)
        repo.updateStatus(id, AppointmentStatus.COMPLETED)
    }
}

class GetAppointmentUseCase(
    private val repo: AppointmentRepository,
) {
    fun execute(id: AppointmentId): Appointment = repo.findByAppointmentId(id) ?: throw AppointmentNotFoundException(id)
}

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
