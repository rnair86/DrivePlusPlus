package org.rnair.driveplusplus.userservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.transaction.Transactional
import jakarta.ws.rs.PATCH
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStatusRequest
import java.util.UUID

@Path("/api/v1/users")
class UserResource(
    private val updateAccountStatus: UpdateAccountStatus,
) {
    @PATCH
    @Path("/{id}/status")
    @RolesAllowed("ADMIN")
    @Transactional
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Status updated"),
            APIResponse(
                responseCode = "404",
                description = "User not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun updateStatus(
        @PathParam("id") id: UUID,
        request: UpdateStatusRequest,
    ): Response {
        updateAccountStatus.execute(UserId(id), request.status)
        return Response.noContent().build()
    }
}
