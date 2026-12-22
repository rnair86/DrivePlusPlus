package org.rnair.driveplusplus.notificationservice.web.api

import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.Path
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.notificationservice.application.usecase.GetNotificationHistoryUseCase
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.web.dtos.NotificationLogResponse
import java.time.Instant
import java.util.UUID

@Path("/api/v1/notifications")
@Authenticated
class NotificationHistoryResource(
    private val getNotificationHistoryUseCase: GetNotificationHistoryUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @GET
    @RunOnVirtualThread
    fun history(
        @QueryParam("userId") userId: UUID? = null,
        @QueryParam("eventType") eventType: NotificationEventType? = null,
        @QueryParam("from") from: Instant? = null,
        @QueryParam("to") to: Instant? = null,
    ): Response {
        val entries = getNotificationHistoryUseCase.execute(scopedUserId(userId), eventType, from, to).map(::toResponse)
        return Response.ok(entries).build()
    }

    // Compared as text against UUID.toString(). UUID.fromString also accepts uppercase and short groups.
    private fun scopedUserId(requested: UUID?): UUID? {
        if ("ADMIN" in securityIdentity.roles) return requested
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val canonical =
            subject?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()?.takeIf { it.toString() == raw }
            } ?: throw ForbiddenException()
        if (requested != null && requested.toString() != subject) throw ForbiddenException()
        return canonical
    }

    private fun toResponse(entry: NotificationLogEntry) =
        NotificationLogResponse(
            entry.id,
            entry.userId,
            entry.sourceEventId,
            entry.eventType.name,
            entry.channel.name,
            entry.status.name,
            entry.providerMessageId,
            entry.sentAt,
            entry.errorMessage,
        )
}
