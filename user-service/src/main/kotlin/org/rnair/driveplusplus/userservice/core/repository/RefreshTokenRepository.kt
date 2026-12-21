package org.rnair.driveplusplus.userservice.core.repository

import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.UserId
import java.time.Instant
import java.util.UUID

interface RefreshTokenRepository {
    fun save(token: RefreshToken): RefreshToken

    /** Always reads committed state from the database, bypassing any entity cache. */
    fun findTokenById(id: UUID): RefreshToken?

    fun findByTokenHash(tokenHash: String): RefreshToken?

    fun claimForReplacement(
        id: UUID,
        now: Instant,
    ): Boolean

    fun revokeFamily(
        familyId: UUID,
        now: Instant,
    )

    fun revokeAllForUser(
        userId: UserId,
        now: Instant,
    )

    fun deleteExpiredForUser(
        userId: UserId,
        now: Instant,
    )

    /**
     * Deletes up to [batchSize] rows with `expires_at <= cutoff`, skipping rows another
     * transaction holds. Returns how many were deleted. Unexpired rows (including replaced
     * or revoked ones needed for replay detection) are never touched.
     */
    fun deleteExpiredBatch(
        cutoff: Instant,
        batchSize: Int,
    ): Int
}
