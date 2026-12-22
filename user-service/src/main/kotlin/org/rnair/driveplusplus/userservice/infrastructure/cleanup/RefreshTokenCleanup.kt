package org.rnair.driveplusplus.userservice.infrastructure.cleanup

import io.quarkus.logging.Log
import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import java.time.Instant

/** Removes expired refresh-token rows in bounded transactions. Stops between batches when interrupted. */
@ApplicationScoped
class RefreshTokenCleanup(
    private val repository: RefreshTokenRepository,
    @ConfigProperty(name = "dpp.auth.refresh-token.cleanup.batch-size", defaultValue = "500") private val batchSize: Int,
) {
    init {
        require(batchSize > 0) { "dpp.auth.refresh-token.cleanup.batch-size must be positive" }
    }

    /** Returns the number of rows deleted. Unexpired rows (including replaced or revoked ones) are never touched. */
    fun purge(now: Instant = Instant.now()): Int {
        var total = 0
        do {
            val deleted = QuarkusTransaction.requiringNew().call { repository.deleteExpiredBatch(now, batchSize) }
            total += deleted
        } while (deleted == batchSize && !Thread.currentThread().isInterrupted)
        if (total > 0) Log.infof("Refresh token cleanup removed %d expired rows", total)
        return total
    }
}
