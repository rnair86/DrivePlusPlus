package org.rnair.driveplusplus.userservice.web.api

import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.ws.rs.BadRequestException
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.NotAuthorizedException
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.core.HttpHeaders
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.infrastructure.adapter.GetRecipientEmailAdapter
import org.rnair.driveplusplus.userservice.web.dtos.RecipientEmailResponse
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

// Outside /api, so the public Traefik route for /api/v1/users does not publish this read.
@Path("/internal/recipients")
class RecipientEmailResource(
    private val getRecipientEmailUseCase: GetRecipientEmailAdapter,
    private val securityIdentity: SecurityIdentity,
    @param:ConfigProperty(name = "dpp.notification-client.username") private val username: String,
    @param:ConfigProperty(name = "dpp.notification-client.password") private val password: String,
) {
    @GET
    @Path("/{userId}/email")
    @RunOnVirtualThread
    fun email(
        @PathParam("userId") userId: String,
        @HeaderParam(HttpHeaders.AUTHORIZATION) authorization: String?,
    ): RecipientEmailResponse {
        if (securityIdentity.principal is JsonWebToken) throw ForbiddenException()
        val expected = "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        val presented = authorization.orEmpty()
        val matches =
            MessageDigest.isEqual(
                presented.toByteArray(Charsets.UTF_8),
                expected.toByteArray(Charsets.UTF_8),
            )
        if (!matches) throw NotAuthorizedException("Basic")
        val id = runCatching { UUID.fromString(userId) }.getOrNull()?.takeIf { it.toString() == userId } ?: throw BadRequestException()
        return RecipientEmailResponse(getRecipientEmailUseCase.execute(UserId(id)))
    }
}
