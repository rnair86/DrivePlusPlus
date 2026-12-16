package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.paging.PageRequest
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.infrastructure.adapter.GetStudentAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.RegisterStudentAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.SearchStudentsAdapter
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UpdateStudentProfileAdapter
import org.rnair.driveplusplus.userservice.web.dtos.RegisterStudentRequest
import org.rnair.driveplusplus.userservice.web.dtos.StudentResponse
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStudentProfileRequest
import java.util.UUID

@Path("/api/v1/students")
class StudentResource(
    private val registerStudentUseCase: RegisterStudentAdapter,
    private val getStudentUseCase: GetStudentAdapter,
    private val searchStudentsUseCase: SearchStudentsAdapter,
    private val updateStudentProfileUseCase: UpdateStudentProfileAdapter,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun register(request: RegisterStudentRequest): Response {
        val p =
            registerStudentUseCase.execute(
                RegisterStudentCommand(
                    request.email,
                    request.password,
                    request.firstName,
                    request.lastName,
                    request.phone,
                    request.dateOfBirth,
                    request.guardianContact,
                ),
            )
        return Response.status(201).entity(toResponse(p)).build()
    }

    @GET
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun get(
        @PathParam("id") id: UUID,
    ): StudentResponse {
        requireAdminOrOwner(id)
        return toResponse(getStudentUseCase.execute(UserId(id)))
    }

    @GET
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun search(
        @QueryParam("q") q: String?,
        @QueryParam("page") page: Int?,
        @QueryParam("size") size: Int?,
    ) = searchStudentsUseCase.execute(q, PageRequest(page ?: 0, size ?: 20))

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun update(
        @PathParam("id") id: UUID,
        request: UpdateStudentProfileRequest,
    ): StudentResponse {
        requireAdminOrOwner(id)
        val current = getStudentUseCase.execute(UserId(id))
        return toResponse(
            updateStudentProfileUseCase.execute(
                current.copy(
                    firstName = request.firstName,
                    lastName = request.lastName,
                    phone = request.phone,
                    guardianContact = request.guardianContact,
                ),
            ),
        )
    }

    private fun requireAdminOrOwner(targetId: UUID) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val subjectId = subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (UserRole.STUDENT.name !in securityIdentity.roles || subjectId != targetId) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(p: StudentProfile) = StudentResponse(p.userId.value, "", p.firstName, p.lastName, p.licenseStage.name)
}
