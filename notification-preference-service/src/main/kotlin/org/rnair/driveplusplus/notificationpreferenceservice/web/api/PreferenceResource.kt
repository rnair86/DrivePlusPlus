package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.security.Authenticated
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.PUT
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.GetPreferenceMatrixUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.PreferenceResponse
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.TogglePreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferencesRequest
import java.util.UUID

@Path("/api/v1/users/{userId}/preferences")
@Authenticated
class PreferenceResource(
    private val upsertPreferencesUseCase: UpsertPreferencesUseCase,
    private val getPreferenceMatrixUseCase: GetPreferenceMatrixUseCase,
    private val togglePreferenceUseCase: TogglePreferenceUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @GET
    @RunOnVirtualThread
    fun list(
        @PathParam("userId") userId: UUID,
    ): List<PreferenceResponse> {
        requireOwner(userId)
        return getPreferenceMatrixUseCase.execute(userId).map(::toResponse)
    }

    @PUT
    @RunOnVirtualThread
    fun upsert(
        @PathParam("userId") userId: UUID,
        request: UpsertPreferencesRequest,
    ): Response {
        requireOwner(userId)
        val saved = upsertPreferencesUseCase.execute(userId, request.preferences.map { toDomain(userId, it) })
        return Response.ok(saved.map(::toResponse)).build()
    }

    @PUT
    @Path("/{eventType}/{channel}")
    @RunOnVirtualThread
    fun toggle(
        @PathParam("userId") userId: UUID,
        @PathParam("eventType") eventType: NotificationEventType,
        @PathParam("channel") channel: NotificationChannel,
        request: TogglePreferenceRequest,
    ): Response {
        requireOwner(userId)
        val saved = togglePreferenceUseCase.execute(userId, eventType, channel, request.enabled)
        return Response.ok(toResponse(saved)).build()
    }

    // Compared as text against the canonical form user-service issues. UUID.fromString would also
    // accept uppercase and short-segment spellings that normalize to the same account.
    private fun requireOwner(userId: UUID) {
        if ((securityIdentity.principal as? JsonWebToken)?.subject != userId.toString()) throw ForbiddenException()
    }

    private fun toDomain(
        userId: UUID,
        request: UpsertPreferenceRequest,
    ) = NotificationPreference(
        userId = userId,
        eventType = request.eventType,
        channel = request.channel,
        enabled = request.enabled,
        quietHoursStart = request.quietHoursStart,
        quietHoursEnd = request.quietHoursEnd,
    )

    private fun toResponse(preference: NotificationPreference) =
        PreferenceResponse(
            preference.userId,
            preference.eventType.name,
            preference.channel.name,
            preference.enabled,
            preference.quietHoursStart,
            preference.quietHoursEnd,
        )
}
