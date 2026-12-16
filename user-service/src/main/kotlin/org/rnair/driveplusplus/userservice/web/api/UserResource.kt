package org.rnair.driveplusplus.userservice.web.api

import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.transaction.Transactional
import jakarta.ws.rs.PATCH
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.core.Response
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UpdateAccountStatusAdapter
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStatusRequest
import java.util.UUID

@Path("/api/v1/users")
class UserResource(
    private val updateAccountStatusUseCase: UpdateAccountStatusAdapter,
) {
    @PATCH
    @Path("/{id}/status")
    @RolesAllowed("ADMIN")
    @Transactional
    @RunOnVirtualThread
    fun updateStatus(
        @PathParam("id") id: UUID,
        request: UpdateStatusRequest,
    ): Response {
        updateAccountStatusUseCase.execute(UserId(id), request.status)
        return Response.noContent().build()
    }
}
