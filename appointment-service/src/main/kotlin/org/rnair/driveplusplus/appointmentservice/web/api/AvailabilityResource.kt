package org.rnair.driveplusplus.appointmentservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.appointmentservice.application.usecase.DefineAvailability
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAvailableSlotsUseCase
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.web.dtos.AvailabilityResponse
import org.rnair.driveplusplus.appointmentservice.web.dtos.DefineAvailabilityRequest
import java.util.UUID

@Path("/api/v1/availability")
class AvailabilityResource(
    private val defineAvailabilityUseCase: DefineAvailability,
    private val getAvailableSlotsUseCase: GetAvailableSlotsUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Availability defined",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = AvailabilityResponse::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Invalid availability interval",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun define(request: DefineAvailabilityRequest): Response {
        requireSelfOrAdmin(request.instructorId)
        val slot =
            defineAvailabilityUseCase.execute(
                request.instructorId,
                request.dayOfWeek,
                request.startTime,
                request.endTime,
            )
        return Response.status(201).entity(toResponse(slot)).build()
    }

    @GET
    @Authenticated
    @RunOnVirtualThread
    fun list(
        @QueryParam("instructorId") instructorId: UUID,
    ): List<AvailabilityResponse> = getAvailableSlotsUseCase.execute(instructorId).map(::toResponse)

    // Match the raw subject to UUID.toString(). Parsing would also accept uppercase and short groups.
    private fun requireSelfOrAdmin(instructorId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        if ("INSTRUCTOR" !in securityIdentity.roles || subject != instructorId.toString()) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(slot: AvailabilitySlot) =
        AvailabilityResponse(
            slot.id.value,
            slot.instructorId,
            slot.dayOfWeek.name,
            slot.startTime,
            slot.endTime,
        )
}
