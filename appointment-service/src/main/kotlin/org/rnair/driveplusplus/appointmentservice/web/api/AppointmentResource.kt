package org.rnair.driveplusplus.appointmentservice.web.api

import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.appointmentservice.application.usecase.BookAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CompleteAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.ListAppointmentsUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentFinalStateException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentNotFoundException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.web.dtos.AppointmentResponse
import org.rnair.driveplusplus.appointmentservice.web.dtos.BookAppointmentRequest
import org.rnair.driveplusplus.appointmentservice.web.dtos.RescheduleAppointmentRequest
import java.time.Instant
import java.util.UUID

@Path("/api/v1/appointments")
class AppointmentResource(
    private val bookAppointmentUseCase: BookAppointmentUseCase,
    private val listAppointmentsUseCase: ListAppointmentsUseCase,
    private val rescheduleAppointmentUseCase: RescheduleAppointmentUseCase,
    private val cancelAppointmentUseCase: CancelAppointmentUseCase,
    private val completeAppointmentUseCase: CompleteAppointmentUseCase,
    private val getAppointmentUseCase: GetAppointmentUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun book(request: BookAppointmentRequest): Response {
        requireSelfOrAdmin(request.studentId)
        val appointment =
            bookAppointmentUseCase.execute(
                request.studentId,
                request.instructorId,
                request.startAt,
                request.endAt,
                request.pickupLocation,
            )
        return Response.status(201).entity(toResponse(appointment)).build()
    }

    @GET
    @RolesAllowed("ADMIN", "STUDENT", "INSTRUCTOR")
    @RunOnVirtualThread
    fun list(
        @QueryParam("studentId") studentId: UUID?,
        @QueryParam("instructorId") instructorId: UUID?,
        @QueryParam("from") from: Instant?,
        @QueryParam("to") to: Instant?,
    ): List<AppointmentResponse> {
        val roles = securityIdentity.roles
        val appointments =
            when {
                "ADMIN" in roles -> {
                    listAppointmentsUseCase.execute(studentId, instructorId, from, to)
                }

                "INSTRUCTOR" in roles -> {
                    if (instructorId != null && instructorId.toString() != subject()) throw ForbiddenException()
                    listAppointmentsUseCase.execute(studentId, subjectId(), from, to)
                }

                "STUDENT" in roles -> {
                    if (studentId != null && studentId.toString() != subject()) throw ForbiddenException()
                    listAppointmentsUseCase.execute(subjectId(), instructorId, from, to)
                }

                else -> {
                    throw ForbiddenException()
                }
            }
        return appointments.map(::toResponse)
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun reschedule(
        @PathParam("id") id: UUID,
        request: RescheduleAppointmentRequest,
    ): AppointmentResponse {
        requireStudentMutationRole()
        val appointment = loadForMutation(AppointmentId(id))
        requireOwningStudent(appointment)
        requireMutable(appointment)
        return toResponse(rescheduleAppointmentUseCase.execute(AppointmentId(id), request.startAt, request.endAt))
    }

    @DELETE
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun cancel(
        @PathParam("id") id: UUID,
    ): Response {
        requireStudentMutationRole()
        val appointment = loadForMutation(AppointmentId(id))
        requireOwningStudent(appointment)
        requireMutable(appointment)
        cancelAppointmentUseCase.execute(AppointmentId(id))
        return Response.noContent().build()
    }

    @POST
    @Path("/{id}/complete")
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @RunOnVirtualThread
    fun complete(
        @PathParam("id") id: UUID,
    ): Response {
        if ("ADMIN" !in securityIdentity.roles && "INSTRUCTOR" !in securityIdentity.roles) throw ForbiddenException()
        val appointment = loadForMutation(AppointmentId(id))
        if ("ADMIN" !in securityIdentity.roles && subject() != appointment.instructorId.toString()) throw ForbiddenException()
        requireMutable(appointment)
        completeAppointmentUseCase.execute(AppointmentId(id))
        return Response.noContent().build()
    }

    // Match the raw subject to UUID.toString(). Parsing would also accept uppercase and short groups.
    private fun requireSelfOrAdmin(studentId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles || subject() != studentId.toString()) {
            throw ForbiddenException()
        }
    }

    private fun requireStudentMutationRole() {
        if ("ADMIN" in securityIdentity.roles) return
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles) throw ForbiddenException()
    }

    private fun requireOwningStudent(appointment: Appointment) {
        if ("ADMIN" in securityIdentity.roles) return
        if (subject() != appointment.studentId.toString()) throw ForbiddenException()
    }

    // Non-admins get 403 for a missing appointment too, so the response cannot reveal whether an ID exists.
    private fun loadForMutation(id: AppointmentId): Appointment =
        try {
            getAppointmentUseCase.execute(id)
        } catch (missing: AppointmentNotFoundException) {
            if ("ADMIN" in securityIdentity.roles) throw missing
            throw ForbiddenException()
        }

    private fun subject(): String? = (securityIdentity.principal as? JsonWebToken)?.subject

    private fun subjectId(): UUID =
        subject()
            ?.let { runCatching { UUID.fromString(it) }.getOrNull()?.takeIf { uuid -> uuid.toString() == it } }
            ?: throw ForbiddenException()

    // Final-state appointments cannot be rescheduled, cancelled, or completed again. Full transition
    // rules belong to DPP-36; this guard stops the student-reachable reversals DPP-20 would otherwise open.
    private fun requireMutable(appointment: Appointment) {
        if (appointment.status in FINAL_STATUSES) {
            throw AppointmentFinalStateException(appointment.id, appointment.status)
        }
    }

    private companion object {
        val FINAL_STATUSES = setOf(AppointmentStatus.COMPLETED, AppointmentStatus.CANCELLED, AppointmentStatus.NO_SHOW)
    }

    private fun toResponse(appointment: Appointment) =
        AppointmentResponse(
            appointment.id.value,
            appointment.studentId,
            appointment.instructorId,
            appointment.vehicleId,
            appointment.startAt,
            appointment.endAt,
            appointment.pickupLocation,
            appointment.status.name,
            appointment.notes,
            appointment.reminderSentAt,
        )
}
