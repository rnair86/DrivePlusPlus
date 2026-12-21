package org.rnair.driveplusplus.userservice.application.usecase

import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Clock
import java.time.Instant
import java.util.UUID

sealed interface RefreshResult {
    data class Refreshed(
        val accessToken: String,
        val refreshToken: String,
        val refreshTokenExpiresAt: Instant,
    ) : RefreshResult

    data object Unauthorized : RefreshResult
}

interface RefreshSession {
    fun execute(rawToken: String): RefreshResult
}

class RefreshSessionUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val tokenIssuer: TokenIssuer,
    private val clock: Clock = Clock.systemUTC(),
    private val tokenGenerator: () -> String = RefreshTokenCodec::generateRawToken,
) : RefreshSession {
    override fun execute(rawToken: String): RefreshResult {
        val tokenHash = RefreshTokenCodec.sha256Hex(rawToken)
        val existing = refreshTokenRepository.findByTokenHash(tokenHash) ?: return RefreshResult.Unauthorized
        val account = userAccountRepository.findByIdForUpdate(existing.userId) ?: return RefreshResult.Unauthorized
        val now = clock.instant()
        if (!refreshTokenRepository.claimForReplacement(existing.id, now)) {
            val current = refreshTokenRepository.findTokenById(existing.id)
            if (current?.replacedAt != null) {
                refreshTokenRepository.revokeFamily(existing.familyId, now)
            }
            return RefreshResult.Unauthorized
        }
        if (account.status != AccountStatus.ACTIVE) {
            refreshTokenRepository.revokeFamily(existing.familyId, now)
            return RefreshResult.Unauthorized
        }
        val newRawToken = tokenGenerator()
        refreshTokenRepository.save(
            RefreshToken(
                id = UUID.randomUUID(),
                userId = account.id,
                familyId = existing.familyId,
                tokenHash = RefreshTokenCodec.sha256Hex(newRawToken),
                expiresAt = existing.expiresAt,
            ),
        )
        return RefreshResult.Refreshed(
            accessToken = tokenIssuer.issue(account.id, account.role),
            refreshToken = newRawToken,
            refreshTokenExpiresAt = existing.expiresAt,
        )
    }
}

interface LogoutSession {
    fun execute(rawToken: String)
}

class LogoutSessionUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val clock: Clock = Clock.systemUTC(),
) : LogoutSession {
    override fun execute(rawToken: String) {
        val existing = refreshTokenRepository.findByTokenHash(RefreshTokenCodec.sha256Hex(rawToken)) ?: return
        userAccountRepository.findByIdForUpdate(existing.userId) ?: return
        refreshTokenRepository.revokeFamily(existing.familyId, clock.instant())
    }
}
