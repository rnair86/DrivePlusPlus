package com.rnair.drivingplusplus.outbox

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
 * Runs the relay on a fixed delay, so ticks of one instance never overlap. Cleanup has its own thread:
 * a send stuck on the broker must not delay it.
 */
@ApplicationScoped
class OutboxRelayScheduler(
    private val relay: OutboxRelay,
    private val cleanup: OutboxCleanup,
    @ConfigProperty(name = "dpp.outbox.relay.enabled", defaultValue = "true") private val enabled: Boolean,
    @ConfigProperty(name = "dpp.outbox.relay.interval", defaultValue = "2s") private val interval: Duration,
    @ConfigProperty(name = "dpp.outbox.cleanup.enabled", defaultValue = "true") private val cleanupEnabled: Boolean,
    @ConfigProperty(name = "dpp.outbox.cleanup.interval", defaultValue = "1h") private val cleanupInterval: Duration,
) {
    private var executor: ScheduledExecutorService? = null
    private var cleanupExecutor: ScheduledExecutorService? = null

    fun onStart(
        @Observes e: StartupEvent,
    ) {
        if (enabled) start()
        if (cleanupEnabled) startCleanup()
    }

    fun onStop(
        @Observes e: ShutdownEvent,
    ) {
        stop()
        stopCleanup()
    }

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

    @Synchronized
    fun startCleanup() {
        if (cleanupExecutor != null) return
        cleanupExecutor =
            Executors
                .newSingleThreadScheduledExecutor { Thread(it, "outbox-cleanup").apply { isDaemon = true } }
                .also {
                    it.scheduleWithFixedDelay(::cleanupTick, cleanupInterval.toMillis(), cleanupInterval.toMillis(), TimeUnit.MILLISECONDS)
                }
    }

    @Synchronized
    fun stopCleanup() {
        cleanupExecutor?.shutdownNow()
        cleanupExecutor = null
    }

    private fun cleanupTick() {
        try {
            cleanup.purge()
        } catch (e: Exception) {
            Log.errorf("Outbox cleanup failed: %s", e.javaClass.simpleName)
        }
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
