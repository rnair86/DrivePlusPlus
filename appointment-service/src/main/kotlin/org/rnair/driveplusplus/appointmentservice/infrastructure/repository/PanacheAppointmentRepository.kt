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
                return when {
                    cause.constraintName == OVERLAP_CONSTRAINT || sqlState == EXCLUSION_VIOLATION -> {
                        SlotConflictException(appointment.instructorId)
                    }

                    cause.constraintName == VALID_INTERVAL_CONSTRAINT -> {
                        InvalidAppointmentIntervalException(appointment.startAt, appointment.endAt)
                    }

                    else -> {
                        error
                    }
                }
            }
            cause = cause.cause
        }
        return error
    }

    override fun findByAppointmentId(id: AppointmentId) = findById(id.value)?.let(AppointmentMapper::toDomain)

    override fun overlapsExisting(
        instructorId: UUID,
        startAt: Instant,
        endAt: Instant,
        excludeId: AppointmentId?,
    ): Boolean {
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

    override fun findStartingWithinWithNoReminderSent(withinHours: Long): List<Appointment> {
        val cutoff = Instant.now().plus(withinHours, ChronoUnit.HOURS)
        return find("startAt <= ?1 and reminderSentAt is null and status = ?2", cutoff, AppointmentStatus.CONFIRMED)
            .list()
            .map(AppointmentMapper::toDomain)
    }

    override fun markReminderSent(id: AppointmentId) {
        update("reminderSentAt = ?1 where id = ?2", Instant.now(), id.value)
    }

    private companion object {
        const val OVERLAP_CONSTRAINT = "appointments_no_instructor_overlap"
        const val VALID_INTERVAL_CONSTRAINT = "appointments_valid_interval"
        const val EXCLUSION_VIOLATION = "23P01"
    }

    override fun updateStatus(
        id: AppointmentId,
        status: AppointmentStatus,
    ) {
        update("status = ?1 where id = ?2", status, id.value)
    }
}
