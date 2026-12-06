package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.PublishPreferenceSnapshotUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.SnapshotResponse

// Rollout trigger for DPP-28: lets an operator rebuild the notification-service cache from this
// service's records without any cross-service database access.
@Path("/api/v1/preferences/snapshot")
@RolesAllowed("ADMIN")
class PreferenceSnapshotResource(
    private val publishPreferenceSnapshotUseCase: PublishPreferenceSnapshotUseCase,
) {
    @POST
    @RunOnVirtualThread
    fun publish() = SnapshotResponse(publishPreferenceSnapshotUseCase.execute())
}
