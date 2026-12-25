package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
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
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.userservice.application.usecase.GetInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.ListInstructorsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructor
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.UpdateInstructorProfileUseCase
import org.rnair.driveplusplus.userservice.core.exceptions.NegativeYearsExperienceException
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.InstructorView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.web.dtos.InstructorResponse
import org.rnair.driveplusplus.userservice.web.dtos.RegisterInstructorRequest
import org.rnair.driveplusplus.userservice.web.dtos.UpdateInstructorProfileRequest
import java.util.UUID

@Path("/api/v1/instructors")
class InstructorResource(
    private val registerInstructor: RegisterInstructor,
    private val getInstructorUseCase: GetInstructorUseCase,
    private val listInstructorsUseCase: ListInstructorsUseCase,
    private val updateInstructorProfileUseCase: UpdateInstructorProfileUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @Transactional
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Instructor registered",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = InstructorResponse::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Email already registered",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Validation failed",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun register(request: RegisterInstructorRequest): Response {
        val p =
            registerInstructor.execute(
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
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Instructor found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = InstructorResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Instructor not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun get(
        @PathParam("id") id: UUID,
    ): InstructorResponse {
        requireAdminOrOwner(id)
        return toResponse(getInstructorUseCase.execute(UserId(id)))
    }

    @GET
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "200", description = "OK"),
            APIResponse(
                responseCode = "422",
                description = "page below 0 or size outside 1 to 100",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun list(
        @QueryParam("q") q: String? = null,
        @QueryParam("page") page: Int? = null,
        @QueryParam("size") size: Int? = null,
    ): PageResult<InstructorResponse> {
        val result = listInstructorsUseCase.execute(q, PageRequest(page ?: 0, size ?: 20))
        return PageResult(result.items.map(::toResponse), result.page, result.size, result.totalElements)
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @Transactional
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Instructor updated",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = InstructorResponse::class))],
            ),
            APIResponse(
                responseCode = "403",
                description = "Not this instructor, or a non-admin changing licenseCertNumber or yearsExperience",
            ),
            APIResponse(
                responseCode = "422",
                description = "yearsExperience below 0",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Instructor not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun update(
        @PathParam("id") id: UUID,
        request: UpdateInstructorProfileRequest,
    ): InstructorResponse {
        requireAdminOrOwner(id)
        val current = getInstructorUseCase.execute(UserId(id))
        requireAdminToChangeCredentials(current.profile, request)
        if (request.yearsExperience != null && request.yearsExperience < 0) throw NegativeYearsExperienceException()
        val updated =
            updateInstructorProfileUseCase.execute(
                current.profile.copy(
                    firstName = request.firstName,
                    lastName = request.lastName,
                    phone = request.phone,
                    specialties = request.specialties,
                    vehicleAssigned = request.vehicleAssigned,
                    licenseCertNumber = request.licenseCertNumber ?: current.profile.licenseCertNumber,
                    yearsExperience = request.yearsExperience ?: current.profile.yearsExperience,
                ),
            )
        return toResponse(current.copy(profile = updated))
    }

    private fun requireAdminOrOwner(targetId: UUID) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val subjectId = subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (UserRole.INSTRUCTOR.name !in securityIdentity.roles || subjectId != targetId) {
            throw ForbiddenException()
        }
    }

    private fun requireAdminToChangeCredentials(
        stored: InstructorProfile,
        request: UpdateInstructorProfileRequest,
    ) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val changesLicense = request.licenseCertNumber != null && request.licenseCertNumber != stored.licenseCertNumber
        val changesExperience = request.yearsExperience != null && request.yearsExperience != stored.yearsExperience
        if (changesLicense || changesExperience) throw ForbiddenException()
    }

    private fun toResponse(view: InstructorView) =
        with(view.profile) {
            InstructorResponse(
                userId.value,
                view.email,
                view.status,
                firstName,
                lastName,
                phone,
                licenseCertNumber,
                yearsExperience,
                specialties,
                vehicleAssigned,
            )
        }
}
