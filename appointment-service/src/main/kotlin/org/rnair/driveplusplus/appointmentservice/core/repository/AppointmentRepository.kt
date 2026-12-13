package org.rnair.driveplusplus.appointmentservice.core.repository

import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import java.time.Instant
import java.util.UUID

interface AppointmentRepository {
    fun save(appointment: Appointment): Appointment

    fun findByAppointmentId(id: AppointmentId): Appointment?

    /**
     * Loads the appointment with its row locked for the caller's transaction, so a concurrent
     * reminder claim cannot change the reminder bookkeeping between this read and the save.
     */
    fun findByAppointmentIdForUpdate(id: AppointmentId): Appointment?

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

    /** Marks the reminders this transaction claimed. A concurrent claim skips locked rows. */
    fun claimDueReminders(withinHours: Long): List<Appointment>

    /**
     * Points the appointment at the reminder event this transaction is about to store, but only
     * while [scheduledStart] is still the current start and the reminder was claimed for it.
     * Returns false when the schedule has moved on, so a stale job publishes nothing.
     */
    fun recordReminderEvent(
        id: AppointmentId,
        eventId: UUID,
        scheduledStart: Instant,
    ): Boolean

    fun updateStatus(
        id: AppointmentId,
        status: AppointmentStatus,
    )
}
