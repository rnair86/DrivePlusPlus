package org.rnair.driveplusplus.courseservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.security.Authenticated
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
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.courseservice.application.usecase.BatchSeats
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSession
import org.rnair.driveplusplus.courseservice.application.usecase.CreateClassBatch
import org.rnair.driveplusplus.courseservice.application.usecase.GetBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListBatchesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListSessionsForBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.seats
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.web.dtos.BatchResponse
import org.rnair.driveplusplus.courseservice.web.dtos.CreateBatchRequest
import org.rnair.driveplusplus.courseservice.web.dtos.RescheduleSessionRequest
import org.rnair.driveplusplus.courseservice.web.dtos.ScheduleSessionRequest
import org.rnair.driveplusplus.courseservice.web.dtos.SessionResponse
import java.util.UUID

@Path("/api/v1/batches")
class BatchResource(
    private val createClassBatchUseCase: CreateClassBatch,
    private val listBatchesUseCase: ListBatchesUseCase,
    private val getBatchUseCase: GetBatchUseCase,
    private val listSessionsForBatchUseCase: ListSessionsForBatchUseCase,
    private val scheduleSessionUseCase: ScheduleSession,
    private val rescheduleSessionUseCase: RescheduleSession,
    private val cancelSessionUseCase: CancelSession,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Batch created",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = BatchResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Course not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Course is inactive",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Capacity below 1 or end date before start date",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun create(request: CreateBatchRequest): Response {
        requireAdmin()
        val batch =
            createClassBatchUseCase.execute(
                CourseId(request.courseId),
                request.instructorId,
                request.startDate,
                request.endDate,
                request.capacity,
            )
        return Response.status(201).entity(toResponse(batch.seats(0))).build()
    }

    @GET
    @Authenticated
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
        @QueryParam("courseId") courseId: UUID? = null,
        @QueryParam("instructorId") instructorId: UUID? = null,
        @QueryParam("status") status: BatchStatus? = null,
        @QueryParam("page") page: Int? = null,
        @QueryParam("size") size: Int? = null,
    ): PageResult<BatchResponse> {
        val result =
            listBatchesUseCase.execute(
                courseId?.let(::CourseId),
                instructorId,
                status,
                PageRequest(page ?: 0, size ?: 20),
            )
        return PageResult(result.items.map(::toResponse), result.page, result.size, result.totalElements)
    }

    @GET
    @Authenticated
    @Path("/{id}")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Batch with its seats left",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = BatchResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Batch not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun get(
        @PathParam("id") id: UUID,
    ): BatchResponse = toResponse(getBatchUseCase.execute(BatchId(id)))

    @GET
    @Authenticated
    @Path("/{id}/sessions")
    @RunOnVirtualThread
    fun listSessions(
        @PathParam("id") id: UUID,
    ): List<SessionResponse> = listSessionsForBatchUseCase.execute(BatchId(id)).map(::toSession)

    @POST
    @Path("/{id}/sessions")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Session scheduled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = SessionResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Batch not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Session date outside batch range or invalid time interval",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun schedule(
        @PathParam("id") id: UUID,
        request: ScheduleSessionRequest,
    ): Response {
        requireAdmin()
        val session =
            scheduleSessionUseCase.execute(
                BatchId(id),
                request.sessionDate,
                request.startTime,
                request.endTime,
                request.location,
            )
        return Response.status(201).entity(toSession(session)).build()
    }

    @PUT
    @Path("/{id}/sessions/{sessionId}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Session rescheduled",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = SessionResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Session or batch not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Session is not planned",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Session date outside batch range or invalid time interval",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun reschedule(
        @PathParam("id") id: UUID,
        @PathParam("sessionId") sessionId: UUID,
        request: RescheduleSessionRequest,
    ): SessionResponse {
        requireAdmin()
        val session =
            rescheduleSessionUseCase.execute(
                BatchId(id),
                SessionId(sessionId),
                request.sessionDate,
                request.startTime,
                request.endTime,
            )
        return toSession(session)
    }

    @DELETE
    @Path("/{id}/sessions/{sessionId}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Session cancelled"),
            APIResponse(
                responseCode = "404",
                description = "Session or batch not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Session is not planned",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun cancel(
        @PathParam("id") id: UUID,
        @PathParam("sessionId") sessionId: UUID,
    ): Response {
        requireAdmin()
        cancelSessionUseCase.execute(BatchId(id), SessionId(sessionId))
        return Response.noContent().build()
    }

    private fun requireAdmin() {
        if ("ADMIN" !in securityIdentity.roles) throw ForbiddenException()
    }

    private fun toResponse(seats: BatchSeats) =
        with(seats.batch) {
            BatchResponse(
                id.value,
                courseId.value,
                instructorId,
                startDate,
                endDate,
                capacity,
                status.name,
                seats.seatsLeft,
            )
        }

    private fun toSession(session: ClassSession) =
        SessionResponse(
            session.id.value,
            session.batchId.value,
            session.sessionDate,
            session.startTime,
            session.endTime,
            session.location,
            session.status.name,
        )
}
