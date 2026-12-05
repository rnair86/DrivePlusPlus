package org.rnair.driveplusplus.userservice.infrastructure.outbox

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

/** Runs the relay on a fixed delay, so ticks of one instance never overlap. */
@ApplicationScoped
class OutboxRelayScheduler(
    private val relay: OutboxRelay,
    @ConfigProperty(name = "dpp.outbox.relay.enabled", defaultValue = "true") private val enabled: Boolean,
    @ConfigProperty(name = "dpp.outbox.relay.interval", defaultValue = "2s") private val interval: Duration,
) {
    private var executor: ScheduledExecutorService? = null

    fun onStart(
        @Observes e: StartupEvent,
    ) {
        if (enabled) start()
    }

    fun onStop(
        @Observes e: ShutdownEvent,
    ) = stop()

    @Synchronized
    fun start() {
        if (executor != null) return
        executor =
            Executors
                .newSingleThreadScheduledExecutor { Thread(it, "outbox-relay").apply { isDaemon = true } }
                .also { it.scheduleWithFixedDelay(::tick, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS) }
    }

    @Synchronized
    fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    private fun tick() {
        try {
            relay.drain()
        } catch (e: Exception) {
            // A thrown exception would cancel all later runs
            Log.errorf("Outbox relay tick failed: %s", e.javaClass.simpleName)
        }
    }
}
