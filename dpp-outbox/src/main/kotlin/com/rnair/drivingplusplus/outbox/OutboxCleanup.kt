package com.rnair.drivingplusplus.outbox

import io.quarkus.logging.Log
import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.Duration
import java.time.Instant

/** Removes published and suppressed rows after the retention period, one bounded transaction per batch. Stops between batches when interrupted. */
@ApplicationScoped
class OutboxCleanup(
    private val repository: OutboxRepository,
    @ConfigProperty(name = "dpp.outbox.cleanup.retention", defaultValue = "7d") private val retention: Duration,
    @ConfigProperty(name = "dpp.outbox.cleanup.batch-size", defaultValue = "500") private val batchSize: Int,
) {
    /** Returns the number of rows deleted. Pending rows are never touched. */
    fun purge(now: Instant = Instant.now()): Int {
        val cutoff = now.minus(retention)
        var total = 0
        do {
            val deleted = QuarkusTransaction.requiringNew().call { repository.deleteFinishedBefore(cutoff, batchSize) }
            total += deleted
        } while (deleted == batchSize && !Thread.currentThread().isInterrupted)
        if (total > 0) Log.infof("Outbox cleanup removed %d finished rows", total)
        return total
    }
}
