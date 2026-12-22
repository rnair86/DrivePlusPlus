package org.rnair.driveplusplus.courseservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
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
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudent
import org.rnair.driveplusplus.courseservice.application.usecase.GetEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListEnrollmentsForStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollment
import org.rnair.driveplusplus.courseservice.core.exceptions.EnrollmentNotFoundException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.web.dtos.EnrollRequest
import org.rnair.driveplusplus.courseservice.web.dtos.EnrollmentResponse
import java.util.UUID

@Path("/api/v1/enrollments")
class EnrollmentResource(
    private val enrollStudentUseCase: EnrollStudent,
    private val listEnrollmentsForStudentUseCase: ListEnrollmentsForStudentUseCase,
    private val getEnrollmentUseCase: GetEnrollmentUseCase,
    private val withdrawEnrollmentUseCase: WithdrawEnrollment,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Student enrolled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = EnrollmentResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Batch or course not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Course inactive, batch not scheduled, batch at capacity, or already enrolled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun enroll(request: EnrollRequest): Response {
        requireSelfOrAdmin(request.studentId)
        val enrollment = enrollStudentUseCase.execute(request.studentId, BatchId(request.batchId))
        return Response.status(201).entity(toResponse(enrollment)).build()
    }

    @GET
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun list(
        @QueryParam("studentId") studentId: UUID,
    ): List<EnrollmentResponse> {
        requireSelfOrAdmin(studentId)
        return listEnrollmentsForStudentUseCase.execute(studentId).map(::toResponse)
    }

    @DELETE
    @Path("/{id}")
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Enrollment withdrawn"),
            APIResponse(
                responseCode = "404",
                description = "Enrollment not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun withdraw(
        @PathParam("id") id: UUID,
    ): Response {
        // Non-admins get 403 for a missing enrollment too, so the response cannot reveal whether an ID exists.
        val enrollment =
            try {
                getEnrollmentUseCase.execute(EnrollmentId(id))
            } catch (missing: EnrollmentNotFoundException) {
                if ("ADMIN" in securityIdentity.roles) throw missing
                throw ForbiddenException()
            }
        requireSelfOrAdmin(enrollment.studentId)
        withdrawEnrollmentUseCase.execute(EnrollmentId(id))
        return Response.noContent().build()
    }

    // Match the raw subject to UUID.toString(). Parsing would also accept uppercase and short groups.
    private fun requireSelfOrAdmin(studentId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles || subject != studentId.toString()) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(enrollment: Enrollment) =
        EnrollmentResponse(
            enrollment.id.value,
            enrollment.studentId,
            enrollment.batchId.value,
            enrollment.enrolledAt,
            enrollment.status.name,
        )
}
