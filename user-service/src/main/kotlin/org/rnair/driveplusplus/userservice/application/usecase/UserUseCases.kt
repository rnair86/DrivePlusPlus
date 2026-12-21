package org.rnair.driveplusplus.userservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class UserStatusChangedPayload(
    val userId: UUID,
    val oldStatus: String,
    val newStatus: String,
)

data class AuthenticationResult(
    val accessToken: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: Instant,
)

interface UpdateAccountStatus {
    fun execute(
        id: UserId,
        newStatus: AccountStatus,
    )
}

interface AuthenticateUser {
    fun execute(
        email: String,
        password: String,
    ): AuthenticationResult
}

class UpdateAccountStatusUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val eventPublisher: DomainEventPublisher,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val clock: Clock = Clock.systemUTC(),
) : UpdateAccountStatus {
    override fun execute(
        id: UserId,
        newStatus: AccountStatus,
    ) {
        val account = userAccountRepository.findByIdForUpdate(id) ?: throw UserNotFoundException(id)
        userAccountRepository.updateStatus(id, newStatus)
        if (newStatus != AccountStatus.ACTIVE) {
            refreshTokenRepository.revokeAllForUser(id, clock.instant())
        }
        eventPublisher.publish(
            EventEnvelope(
                eventType = "user.status.changed",
                source = "identity-service",
                payload = UserStatusChangedPayload(id.value, account.status.name, newStatus.name),
            ),
        )
    }
}

class AuthenticateUserUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val passwordHasher: PasswordHasher,
    private val tokenIssuer: TokenIssuer,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val refreshTokenLifetime: Duration = Duration.ofHours(12),
    private val clock: Clock = Clock.systemUTC(),
    private val tokenGenerator: () -> String = RefreshTokenCodec::generateRawToken,
) : AuthenticateUser {
    override fun execute(
        email: String,
        password: String,
    ): AuthenticationResult {
        // Verify password before locking the user row so wrong-password attempts never hold a FOR UPDATE lock.
        val candidate = userAccountRepository.findByEmail(email) ?: throw InvalidCredentialsException()
        if (!passwordHasher.matches(password, candidate.passwordHash)) throw InvalidCredentialsException()
        val account = userAccountRepository.findByIdForUpdate(candidate.id) ?: throw InvalidCredentialsException()
        // Same failure as a wrong password, so the response does not reveal the account status.
        if (account.status != AccountStatus.ACTIVE) throw InvalidCredentialsException()
        val now = clock.instant()
        val expiresAt = now.plus(refreshTokenLifetime)
        val rawToken = tokenGenerator()
        refreshTokenRepository.deleteExpiredForUser(account.id, now)
        refreshTokenRepository.save(
            RefreshToken(
                id = UUID.randomUUID(),
                userId = account.id,
                familyId = UUID.randomUUID(),
                tokenHash = RefreshTokenCodec.sha256Hex(rawToken),
                expiresAt = expiresAt,
            ),
        )
        return AuthenticationResult(
            accessToken = tokenIssuer.issue(account.id, account.role),
            refreshToken = rawToken,
            refreshTokenExpiresAt = expiresAt,
        )
    }
}
