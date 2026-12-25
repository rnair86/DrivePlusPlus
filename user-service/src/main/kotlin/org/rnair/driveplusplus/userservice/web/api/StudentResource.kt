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
import org.rnair.driveplusplus.userservice.application.usecase.GetStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudent
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.SearchStudentsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentView
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.web.dtos.RegisterStudentRequest
import org.rnair.driveplusplus.userservice.web.dtos.StudentResponse
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStudentProfileRequest
import java.util.UUID

@Path("/api/v1/students")
class StudentResource(
    private val registerStudent: RegisterStudent,
    private val getStudentUseCase: GetStudentUseCase,
    private val searchStudentsUseCase: SearchStudentsUseCase,
    private val updateStudentProfile: UpdateStudentProfile,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Student registered",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = StudentResponse::class))],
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
    fun register(request: RegisterStudentRequest): Response {
        val p =
            registerStudent.execute(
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
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Student found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = StudentResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Student not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun get(
        @PathParam("id") id: UUID,
    ): StudentResponse {
        requireAdminOrOwner(id)
        return toResponse(getStudentUseCase.execute(UserId(id)))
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
    fun search(
        @QueryParam("q") q: String? = null,
        @QueryParam("page") page: Int? = null,
        @QueryParam("size") size: Int? = null,
    ): PageResult<StudentResponse> {
        val result = searchStudentsUseCase.execute(q, PageRequest(page ?: 0, size ?: 20))
        return PageResult(result.items.map(::toResponse), result.page, result.size, result.totalElements)
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    // One transaction from the locking read to the write, so concurrent updates cannot mix.
    @Transactional
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Student updated",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = StudentResponse::class))],
            ),
            APIResponse(
                responseCode = "403",
                description = "Another student's profile, or a non-admin changing dateOfBirth or licenseStage",
            ),
            APIResponse(
                responseCode = "404",
                description = "Student not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Validation failed",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun update(
        @PathParam("id") id: UUID,
        request: UpdateStudentProfileRequest,
    ): StudentResponse {
        requireAdminOrOwner(id)
        val current = getStudentUseCase.executeForUpdate(UserId(id))
        requireAdminToChangeBirthDateOrLicenseStage(current.profile, request)
        val updated =
            updateStudentProfile.execute(
                current.profile.copy(
                    firstName = request.firstName,
                    lastName = request.lastName,
                    phone = request.phone,
                    guardianContact = request.guardianContact,
                    dateOfBirth = request.dateOfBirth ?: current.profile.dateOfBirth,
                    licenseStage = request.licenseStage ?: current.profile.licenseStage,
                ),
            )
        return toResponse(current.copy(profile = updated))
    }

    private fun requireAdminOrOwner(targetId: UUID) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val subjectId = subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        if (UserRole.STUDENT.name !in securityIdentity.roles || subjectId != targetId) {
            throw ForbiddenException()
        }
    }

    private fun requireAdminToChangeBirthDateOrLicenseStage(
        stored: StudentProfile,
        request: UpdateStudentProfileRequest,
    ) {
        if (UserRole.ADMIN.name in securityIdentity.roles) return
        val changesBirthDate = request.dateOfBirth != null && request.dateOfBirth != stored.dateOfBirth
        val changesLicenseStage = request.licenseStage != null && request.licenseStage != stored.licenseStage
        if (changesBirthDate || changesLicenseStage) throw ForbiddenException()
    }

    private fun toResponse(view: StudentView) =
        with(view.profile) {
            StudentResponse(
                userId.value,
                view.email,
                view.status,
                firstName,
                lastName,
                phone,
                dateOfBirth,
                guardianContact,
                licenseStage,
            )
        }
}
