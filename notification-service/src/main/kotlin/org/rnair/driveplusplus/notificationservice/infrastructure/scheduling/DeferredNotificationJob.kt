package org.rnair.driveplusplus.notificationservice.infrastructure.scheduling

import io.quarkus.scheduler.Scheduled
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDeferredDeliveriesUseCase
import java.time.Instant

@ApplicationScoped
class DeferredNotificationJob(
    private val processDeferredDeliveriesUseCase: ProcessDeferredDeliveriesUseCase,
) {
    @Scheduled(every = "1m")
    @RunOnVirtualThread
    fun run() = processDeferredDeliveriesUseCase.execute(clock = Instant::now)
}
