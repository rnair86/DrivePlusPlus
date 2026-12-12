package org.rnair.driveplusplus.appointmentservice.core.repository

import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import java.time.Instant
import java.util.UUID

interface AppointmentRepository {
    fun save(appointment: Appointment): Appointment

    fun findByAppointmentId(id: AppointmentId): Appointment?

    fun overlapsExisting(
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        excludeId: AppointmentId? = null,
    ): Boolean

    fun list(
        studentId: UUID?,
        instructorId: UUID?,
        from: Instant?,
        to: Instant?,
    ): List<Appointment>

    fun findStartingWithinWithNoReminderSent(withinHours: Long): List<Appointment>

    /** Marks the reminders this transaction claimed. A concurrent claim skips locked rows. */
    fun claimDueReminders(withinHours: Long): List<Appointment>

    /** Points the appointment at the reminder event this transaction is about to store. */
    fun recordReminderEvent(
        id: AppointmentId,
        eventId: UUID,
    )

    fun markReminderSent(id: AppointmentId)

    fun updateStatus(
        id: AppointmentId,
        status: AppointmentStatus,
    )
}
