package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.paging.PageRequest
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.transaction.Transactional
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.infrastructure.adapter.GetInstructorAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.ListInstructorsAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.RegisterInstructorAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UpdateInstructorProfileAdapter
import org.rnair.driveplusplus.userservice.web.dtos.InstructorResponse
import org.rnair.driveplusplus.userservice.web.dtos.RegisterInstructorRequest
import org.rnair.driveplusplus.userservice.web.dtos.UpdateInstructorProfileRequest
import java.util.UUID

@Path("/api/v1/instructors")
class InstructorResource(
    private val registerInstructorUseCase: RegisterInstructorAdapter,
    private val getInstructorUseCase: GetInstructorAdapter,
    private val listInstructorsUseCase: ListInstructorsAdapter,
    private val updateInstructorProfileUseCase: UpdateInstructorProfileAdapter,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @Transactional
    @RunOnVirtualThread
    fun register(request: RegisterInstructorRequest): Response {
        val p =
            registerInstructorUseCase.execute(
                RegisterInstructorCommand(
                    request.email,
                    request.password,
                    request.firstName,
                    request.lastName,
                    request.phone,
                    request.licenseCertNumber,
                    request.yearsExperience,
                    request.specialties,
                    request.vehicleAssigned,
                ),
            )
        return Response.status(201).entity(toResponse(p)).build()
    }

    @GET
    @Path("/{id}")
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @RunOnVirtualThread
    fun get(
        @PathParam("id") id: UUID,
    ): InstructorResponse {
        requireAdminOrOwner(id)
        return toResponse(getInstructorUseCase.execute(UserId(id)))
    }

    @GET
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun list(
        @QueryParam("page") page: Int?,
        @QueryParam("size") size: Int?,
    ) = listInstructorsUseCase.execute(PageRequest(page ?: 0, size ?: 20))

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @Transactional
    @RunOnVirtualThread
    fun update(
        @PathParam("id") id: UUID,
        request: UpdateInstructorProfileRequest,
    ): InstructorResponse {
        requireAdminOrOwner(id)
        val current = getInstructorUseCase.execute(UserId(id))
        return toResponse(
            updateInstructorProfileUseCase.execute(
                current.copy(
                    firstName = request.firstName,
                    lastName = request.lastName,
                    phone = request.phone,
                    specialties = request.specialties,
                    vehicleAssigned = request.vehicleAssigned,
                ),
            ),
        )
    }

    private fun requireAdminOrOwner(targetId: UUID) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val subjectId = subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (UserRole.INSTRUCTOR.name !in securityIdentity.roles || subjectId != targetId) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(p: InstructorProfile) = InstructorResponse(p.userId.value, p.firstName, p.lastName, p.specialties)
}
