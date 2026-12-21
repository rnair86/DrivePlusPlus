package org.rnair.driveplusplus.userservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.infrastructure.entities.RefreshTokenJpaEntity
import org.rnair.driveplusplus.userservice.infrastructure.mappers.RefreshTokenMapper
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@ApplicationScoped
class PanacheRefreshTokenRepository :
    RefreshTokenRepository,
    PanacheRepositoryBase<RefreshTokenJpaEntity, UUID> {
    override fun save(token: RefreshToken): RefreshToken {
        val entity = RefreshTokenMapper.toEntity(token)
        persist(entity)
        return RefreshTokenMapper.toDomain(entity)
    }

    override fun findTokenById(id: UUID): RefreshToken? {
        // Detach any cached instance so the query sees bulk updates made after taking the user row lock.
        val em = getEntityManager()
        val cached = em.find(RefreshTokenJpaEntity::class.java, id)
        if (cached != null) {
            em.detach(cached)
        }
        return em
            .createQuery("select r from RefreshTokenJpaEntity r where r.id = :id", RefreshTokenJpaEntity::class.java)
            .setParameter("id", id)
            .resultList
            .firstOrNull()
            ?.let(RefreshTokenMapper::toDomain)
    }

    override fun findByTokenHash(tokenHash: String): RefreshToken? =
        find("tokenHash", tokenHash)
            .firstResult()
            ?.let(RefreshTokenMapper::toDomain)

    override fun claimForReplacement(
        id: UUID,
        now: Instant,
    ): Boolean =
        update(
            "replacedAt = ?1 where id = ?2 and replacedAt is null and revokedAt is null and expiresAt > ?1",
            now,
            id,
        ) == 1

    override fun revokeFamily(
        familyId: UUID,
        now: Instant,
    ) {
        update("revokedAt = ?1 where familyId = ?2 and revokedAt is null", now, familyId)
    }

    override fun revokeAllForUser(
        userId: UserId,
        now: Instant,
    ) {
        update("revokedAt = ?1 where userId = ?2 and revokedAt is null", now, userId.value)
    }

    override fun deleteExpiredForUser(
        userId: UserId,
        now: Instant,
    ) {
        delete("userId = ?1 and expiresAt <= ?2", userId.value, now)
    }

    override fun deleteExpiredBatch(
        cutoff: Instant,
        batchSize: Int,
    ): Int =
        getEntityManager()
            .createNativeQuery(
                """
                delete from refresh_tokens where id in (
                    select id from refresh_tokens
                    where expires_at <= ?1
                    order by id
                    limit ?2
                    for update skip locked
                )
                """.trimIndent(),
            ).setParameter(1, Timestamp.from(cutoff))
            .setParameter(2, batchSize)
            .executeUpdate()
}
