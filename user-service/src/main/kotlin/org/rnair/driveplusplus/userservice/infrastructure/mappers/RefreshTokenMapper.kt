package org.rnair.driveplusplus.userservice.infrastructure.mappers

import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.infrastructure.entities.RefreshTokenJpaEntity

object RefreshTokenMapper {
    fun toDomain(e: RefreshTokenJpaEntity) =
        RefreshToken(
            id = e.id,
            userId = UserId(e.userId),
            familyId = e.familyId,
            tokenHash = e.tokenHash,
            expiresAt = e.expiresAt,
            replacedAt = e.replacedAt,
            revokedAt = e.revokedAt,
        )

    fun toEntity(t: RefreshToken) =
        RefreshTokenJpaEntity().apply {
            id = t.id
            userId = t.userId.value
            familyId = t.familyId
            tokenHash = t.tokenHash
            expiresAt = t.expiresAt
            replacedAt = t.replacedAt
            revokedAt = t.revokedAt
        }
}
