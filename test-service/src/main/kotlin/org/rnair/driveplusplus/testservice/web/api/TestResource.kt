package org.rnair.driveplusplus.testservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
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
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.testservice.application.usecase.CancelTest
import org.rnair.driveplusplus.testservice.application.usecase.GetTestScheduleUseCase
import org.rnair.driveplusplus.testservice.application.usecase.ListTestsForStudentUseCase
import org.rnair.driveplusplus.testservice.application.usecase.RecordTestResult
import org.rnair.driveplusplus.testservice.application.usecase.RescheduleTest
import org.rnair.driveplusplus.testservice.application.usecase.ScheduleTest
import org.rnair.driveplusplus.testservice.core.exceptions.TestInstructorNotAssignedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestPendingResultException
import org.rnair.driveplusplus.testservice.core.exceptions.TestScheduleNotFoundException
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.web.dtos.RecordTestResultRequest
import org.rnair.driveplusplus.testservice.web.dtos.RescheduleTestRequest
import org.rnair.driveplusplus.testservice.web.dtos.ScheduleTestRequest
import org.rnair.driveplusplus.testservice.web.dtos.TestScheduleResponse
import java.util.UUID

@Path("/api/v1/tests")
class TestResource(
    private val scheduleTestUseCase: ScheduleTest,
    private val listTestsForStudentUseCase: ListTestsForStudentUseCase,
    private val rescheduleTestUseCase: RescheduleTest,
    private val cancelTestUseCase: CancelTest,
    private val recordTestResultUseCase: RecordTestResult,
    private val getTestScheduleUseCase: GetTestScheduleUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Test scheduled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = TestScheduleResponse::class))],
            ),
        ],
    )
    fun schedule(request: ScheduleTestRequest): Response {
        requireAdmin()
        val test =
            scheduleTestUseCase.execute(
                request.studentId,
                request.testType,
                request.scheduledAt,
                request.location,
                request.examinerOrInstructorId,
            )
        return Response.status(201).entity(toResponse(test)).build()
    }

    @GET
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun list(
        @QueryParam("studentId") studentId: UUID,
    ): List<TestScheduleResponse> {
        requireOwnStudentOrAdmin(studentId)
        return listTestsForStudentUseCase.execute(studentId).map(::toResponse)
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Test rescheduled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = TestScheduleResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Test schedule not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Test already completed",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun reschedule(
        @PathParam("id") id: UUID,
        request: RescheduleTestRequest,
    ): TestScheduleResponse {
        requireAdmin()
        return toResponse(rescheduleTestUseCase.execute(TestScheduleId(id), request.scheduledAt))
    }

    @DELETE
    @Path("/{id}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Test cancelled"),
            APIResponse(
                responseCode = "404",
                description = "Test schedule not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Test already completed or cancelled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun cancel(
        @PathParam("id") id: UUID,
    ): Response {
        requireAdmin()
        cancelTestUseCase.execute(TestScheduleId(id))
        return Response.noContent().build()
    }

    @POST
    @Path("/{id}/result")
    @RolesAllowed("ADMIN", "INSTRUCTOR")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Test result recorded"),
            APIResponse(
                responseCode = "404",
                description = "Test schedule not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Test already completed or cancelled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Result must be PASS or FAIL",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun recordResult(
        @PathParam("id") id: UUID,
        request: RecordTestResultRequest,
    ): Response {
        if ("ADMIN" !in securityIdentity.roles && "INSTRUCTOR" !in securityIdentity.roles) throw ForbiddenException()
        val testId = TestScheduleId(id)
        try {
            val existing = getTestScheduleUseCase.execute(testId)
            requireCanRecord(existing)
            if (request.result == TestResult.PENDING) throw TestPendingResultException(testId)
            recordTestResultUseCase.execute(
                testId,
                request.result,
                request.notes,
                requiredExaminerId(),
            )
        } catch (denied: TestInstructorNotAssignedException) {
            throw ForbiddenException()
        } catch (missing: TestScheduleNotFoundException) {
            if ("ADMIN" in securityIdentity.roles) throw missing
            throw ForbiddenException()
        }
        return Response.noContent().build()
    }

    private fun toResponse(test: TestSchedule) =
        TestScheduleResponse(
            test.id.value,
            test.studentId,
            test.testType.name,
            test.scheduledAt,
            test.location,
            test.examinerOrInstructorId,
            test.status.name,
            test.result?.name,
            test.resultNotes,
            test.reminderSentAt,
        )

    private fun requireAdmin() {
        if ("ADMIN" !in securityIdentity.roles) throw ForbiddenException()
    }

    private fun requireOwnStudentOrAdmin(studentId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles || subject() != studentId.toString()) {
            throw ForbiddenException()
        }
    }

    private fun requireCanRecord(test: TestSchedule) {
        if ("ADMIN" in securityIdentity.roles) return
        if ("INSTRUCTOR" !in securityIdentity.roles || !test.isAssignedTo(subject())) throw ForbiddenException()
    }

    private fun subject(): String? = (securityIdentity.principal as? JsonWebToken)?.subject

    /** Admins impose no assignment constraint; anyone else must present the canonical subject id text. */
    private fun requiredExaminerId(): UUID? {
        if ("ADMIN" in securityIdentity.roles) return null
        val subject = subject() ?: throw ForbiddenException()
        val parsed = runCatching { UUID.fromString(subject) }.getOrNull()
        if (parsed == null || parsed.toString() != subject) throw ForbiddenException()
        return parsed
    }
}
