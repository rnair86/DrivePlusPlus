package org.rnair.driveplusplus.appointmentservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import org.hibernate.exception.ConstraintViolationException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAppointmentIntervalException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.infrastructure.entities.AppointmentJpaEntity
import org.rnair.driveplusplus.appointmentservice.infrastructure.mappers.AppointmentMapper
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@ApplicationScoped
class PanacheAppointmentRepository :
    AppointmentRepository,
    PanacheRepositoryBase<AppointmentJpaEntity, UUID> {
    override fun save(appointment: Appointment): Appointment {
        val entity = AppointmentMapper.toEntity(appointment)
        val managed =
            if (findById(entity.id) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        try {
            getEntityManager().flush()
        } catch (e: RuntimeException) {
            throw translateViolation(e, appointment)
        }
        return AppointmentMapper.toDomain(managed)
    }

    private fun translateViolation(
        error: RuntimeException,
        appointment: Appointment,
    ): RuntimeException {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is ConstraintViolationException) {
                val sqlState = (cause.cause as? java.sql.SQLException)?.sqlState
                val name = cause.constraintName
                return when {
                    name == OVERLAP_CONSTRAINT || (name == null && sqlState == EXCLUSION_VIOLATION) -> {
                        SlotConflictException(appointment.instructorId)
                    }

                    name == VALID_INTERVAL_CONSTRAINT ||
                        (sqlState == CHECK_VIOLATION && !appointment.endAt.isAfter(appointment.startAt)) -> {
                        InvalidAppointmentIntervalException(appointment.startAt, appointment.endAt)
                    }

                    else -> {
                        error
                    }
                }
            }
            if (cause is java.sql.SQLException && cause.sqlState == DEADLOCK_DETECTED) {
                // Concurrent speculative insertions into the exclusion constraint can
                // deadlock instead of raising 23P01. This flush writes one appointment
                // row, so treat a deadlock from it as slot contention (409); the
                // client can retry the request.
                return SlotConflictException(appointment.instructorId)
            }
            cause = cause.cause
        }
        return error
    }

    override fun findByAppointmentId(id: AppointmentId) = findById(id.value)?.let(AppointmentMapper::toDomain)

    override fun findByAppointmentIdForUpdate(id: AppointmentId) =
        find("id", id.value)
            .withLock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
            .firstResult()
            ?.let(AppointmentMapper::toDomain)

    override fun overlapsExisting(
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        excludeId: AppointmentId?,
    ): Boolean {
        // Serialize booking and rescheduling per instructor for this transaction.
        // Without it, two concurrent exclusion-constraint inserts can deadlock
        // (40P01) instead of one cleanly raising 23P01; the constraint remains the
        // backstop for writers that never take this lock. Callers must already be
        // in a transaction (both use cases are).
        getEntityManager()
            .createNativeQuery("SELECT pg_advisory_xact_lock(hashtextextended(?1, 0))")
            .setParameter(1, instructorId.toString())
            .singleResult
        val clauses =
            mutableListOf(
                "instructorId = ?1",
                "status != ?2",
                "startAt < ?3",
                "endAt > ?4",
            )
        val params = mutableListOf<Any>(instructorId, AppointmentStatus.CANCELLED, endAt, startAt)
        if (excludeId != null) {
            clauses += "id != ?5"
            params += excludeId.value
        }
        return count(clauses.joinToString(" and "), *params.toTypedArray()) > 0
    }

    override fun list(
        studentId: UUID?,
        instructorId: UUID?,
        from: Instant?,
        to: Instant?,
    ): List<Appointment> {
        val clauses = mutableListOf<String>()
        val params = mutableListOf<Any>()
        if (studentId != null) {
            clauses += "studentId = ?${params.size + 1}"
            params += studentId
        }
        if (instructorId != null) {
            clauses += "instructorId = ?${params.size + 1}"
            params += instructorId
        }
        if (from != null) {
            clauses += "startAt >= ?${params.size + 1}"
            params += from
        }
        if (to != null) {
            clauses += "startAt <= ?${params.size + 1}"
            params += to
        }
        val query = if (clauses.isEmpty()) findAll() else find(clauses.joinToString(" and "), *params.toTypedArray())
        return query.list().map(AppointmentMapper::toDomain)
    }

    override fun claimDueReminders(withinHours: Long): List<Appointment> {
        val entityManager = getEntityManager()
        entityManager.flush()
        val cutoff = Instant.now().plus(withinHours, ChronoUnit.HOURS)
        val rows =
            entityManager
                .createNativeQuery(
                    """
                    UPDATE appointments AS appointment
                    SET reminder_sent_at = clock_timestamp()
                    FROM (
                        SELECT id FROM appointments
                        WHERE start_at > clock_timestamp()
                          AND start_at <= :cutoff
                          AND reminder_sent_at IS NULL
                          AND status IN ('CONFIRMED', 'RESCHEDULED')
                        ORDER BY id
                        FOR UPDATE SKIP LOCKED
                    ) AS claimed
                    WHERE appointment.id = claimed.id
                    RETURNING appointment.id, appointment.student_id, appointment.instructor_id, appointment.vehicle_id,
                              appointment.start_at, appointment.end_at, appointment.pickup_location, appointment.status,
                              appointment.notes, appointment.reminder_sent_at
                    """.trimIndent(),
                ).setParameter("cutoff", cutoff)
                .resultList
        entityManager.clear()

        @Suppress("UNCHECKED_CAST")
        return (rows as List<Array<Any?>>).map { row ->
            Appointment(
                id = AppointmentId(row[0] as UUID),
                studentId = row[1] as UUID,
                instructorId = row[2] as UUID,
                vehicleId = row[3] as String?,
                startAt = instant(row[4]),
                endAt = instant(row[5]),
                pickupLocation = row[6] as String?,
                status = AppointmentStatus.valueOf(row[7] as String),
                notes = row[8] as String?,
                reminderSentAt = instantOrNull(row[9]),
            )
        }
    }

    override fun recordReminderEvent(
        id: AppointmentId,
        eventId: UUID,
        scheduledStart: Instant,
    ): Boolean {
        val updated =
            getEntityManager()
                .createNativeQuery(
                    "UPDATE appointments SET reminder_event_id = ?1 WHERE id = ?2 AND start_at = ?3 AND reminder_sent_at IS NOT NULL",
                ).setParameter(1, eventId)
                .setParameter(2, id.value)
                .setParameter(3, scheduledStart)
                .executeUpdate() == 1
        // The native update bypassed the persistence context; drop it so later reads reload the row.
        getEntityManager().clear()
        return updated
    }

    private fun instant(value: Any?): Instant = instantOrNull(value) ?: error("Unexpected timestamp ${value?.javaClass?.name}")

    private fun instantOrNull(value: Any?): Instant? =
        when (value) {
            null -> null
            is Instant -> value
            is java.sql.Timestamp -> value.toInstant()
            is java.time.OffsetDateTime -> value.toInstant()
            else -> error("Unexpected timestamp ${value.javaClass.name}")
        }

    private companion object {
        const val OVERLAP_CONSTRAINT = "appointments_no_instructor_overlap"
        const val VALID_INTERVAL_CONSTRAINT = "appointments_valid_interval"
        const val EXCLUSION_VIOLATION = "23P01"
        const val CHECK_VIOLATION = "23514"
        const val DEADLOCK_DETECTED = "40P01"
    }

    override fun updateStatus(
        id: AppointmentId,
        status: AppointmentStatus,
    ) {
        // Moving a row out of CANCELLED (complete) puts it back under the overlap
        // constraint, so translate a violation the same way save does.
        val appointment = findByAppointmentId(id)
        try {
            update("status = ?1 where id = ?2", status, id.value)
        } catch (e: RuntimeException) {
            if (appointment != null) throw translateViolation(e, appointment)
            throw e
        }
    }
}
