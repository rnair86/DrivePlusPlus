package org.rnair.driveplusplus.courseservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.PATCH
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
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourse
import org.rnair.driveplusplus.courseservice.application.usecase.CreateCourseCommand
import org.rnair.driveplusplus.courseservice.application.usecase.GetCourseUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListCoursesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.SetCourseActive
import org.rnair.driveplusplus.courseservice.application.usecase.UpdateCourse
import org.rnair.driveplusplus.courseservice.core.models.Course
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.CourseType
import org.rnair.driveplusplus.courseservice.web.dtos.CourseResponse
import org.rnair.driveplusplus.courseservice.web.dtos.CreateCourseRequest
import org.rnair.driveplusplus.courseservice.web.dtos.UpdateCourseStatusRequest
import java.util.UUID

@Path("/api/v1/courses")
class CourseResource(
    private val createCourseUseCase: CreateCourse,
    private val getCourseUseCase: GetCourseUseCase,
    private val listCoursesUseCase: ListCoursesUseCase,
    private val updateCourseUseCase: UpdateCourse,
    private val setCourseActiveUseCase: SetCourseActive,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Course created",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = CourseResponse::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Blank or too long title, duration below 1, price out of range or over 2 decimals, or a NUL character",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun create(request: CreateCourseRequest): Response {
        requireAdmin()
        val course =
            createCourseUseCase.execute(
                CreateCourseCommand(
                    request.title,
                    request.description,
                    request.courseType,
                    request.durationHours,
                    request.price,
                ),
            )
        return Response.status(201).entity(toResponse(course)).build()
    }

    @GET
    @Authenticated
    @Path("/{id}")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Course found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = CourseResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Course not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun get(
        @PathParam("id") id: UUID,
    ): CourseResponse = toResponse(getCourseUseCase.execute(CourseId(id)))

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
        @QueryParam("activeOnly") activeOnly: Boolean? = null,
        @QueryParam("type") type: CourseType? = null,
        @QueryParam("page") page: Int? = null,
        @QueryParam("size") size: Int? = null,
    ): PageResult<CourseResponse> {
        val result = listCoursesUseCase.execute(activeOnly ?: false, type, PageRequest(page ?: 0, size ?: 20))
        return PageResult(result.items.map(::toResponse), result.page, result.size, result.totalElements)
    }

    @PUT
    @Path("/{id}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Course updated",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = CourseResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Course not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Blank or too long title, duration below 1, price out of range or over 2 decimals, or a NUL character",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun update(
        @PathParam("id") id: UUID,
        request: CreateCourseRequest,
    ): CourseResponse {
        requireAdmin()
        val current = getCourseUseCase.execute(CourseId(id))
        return toResponse(
            updateCourseUseCase.execute(
                current.copy(
                    title = request.title,
                    description = request.description,
                    courseType = request.courseType,
                    durationHours = request.durationHours,
                    price = request.price,
                ),
            ),
        )
    }

    @PATCH
    @Path("/{id}/status")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "200",
                description = "Course activated or deactivated",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = CourseResponse::class))],
            ),
            APIResponse(responseCode = "400", description = "No body, or active is not true or false"),
            APIResponse(
                responseCode = "404",
                description = "Course not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun updateStatus(
        @PathParam("id") id: UUID,
        // Null when the body is empty or the JSON literal null.
        request: UpdateCourseStatusRequest?,
    ): CourseResponse {
        requireAdmin()
        val active = request?.active ?: throw BadRequestException()
        return toResponse(setCourseActiveUseCase.execute(CourseId(id), active))
    }

    private fun requireAdmin() {
        if ("ADMIN" !in securityIdentity.roles) throw ForbiddenException()
    }

    private fun toResponse(course: Course) =
        CourseResponse(
            course.id.value,
            course.title,
            course.description,
            course.courseType.name,
            course.durationHours,
            course.price,
            course.active,
        )
}
