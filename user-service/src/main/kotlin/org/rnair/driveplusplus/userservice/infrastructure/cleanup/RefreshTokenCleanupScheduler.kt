package org.rnair.driveplusplus.userservice.infrastructure.cleanup

import io.quarkus.logging.Log
import io.quarkus.runtime.ShutdownEvent
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Runs the refresh-token purge on its own thread, so a slow purge never blocks request handling.
 * Runs on a fixed delay, so ticks of one instance never overlap.
 */
@ApplicationScoped
class RefreshTokenCleanupScheduler(
    private val cleanup: RefreshTokenCleanup,
    @ConfigProperty(name = "dpp.auth.refresh-token.cleanup.enabled", defaultValue = "true") private val enabled: Boolean,
    @ConfigProperty(name = "dpp.auth.refresh-token.cleanup.interval", defaultValue = "1h") private val interval: Duration,
) {
    private var executor: ScheduledExecutorService? = null

    fun onStart(
        @Observes e: StartupEvent,
    ) {
        if (enabled) start()
    }

    fun onStop(
        @Observes e: ShutdownEvent,
    ) {
        stop()
    }

    @Synchronized
    fun start() {
        require(!interval.isZero && !interval.isNegative) { "dpp.auth.refresh-token.cleanup.interval must be positive" }
        if (executor != null) return
        executor =
            Executors
                .newSingleThreadScheduledExecutor { Thread(it, "refresh-token-cleanup").apply { isDaemon = true } }
                .also { it.scheduleWithFixedDelay(::tick, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS) }
    }

    @Synchronized
    fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    private fun tick() {
        try {
            cleanup.purge()
        } catch (e: Exception) {
            // A thrown exception would cancel all later runs
            Log.errorf(e, "Refresh token cleanup tick failed: %s", e.javaClass.simpleName)
        }
    }
}
