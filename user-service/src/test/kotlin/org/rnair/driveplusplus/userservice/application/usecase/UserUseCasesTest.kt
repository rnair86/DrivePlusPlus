package org.rnair.driveplusplus.userservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class UserUseCasesTest {
    private val fixedNow = Instant.parse("2026-12-21T06:00:00Z")
    private val fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC)

    @Test
    fun updatesAccountStatusToSuspendedRevokesAllRefreshTokensAndPublishesEvent() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000111"))
        val account = userAccount(accountId, "student@example.com", "stored-hash", UserRole.STUDENT, AccountStatus.ACTIVE)
        val repository = mockk<UserAccountRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val refreshTokens = mockk<RefreshTokenRepository>()
        val envelopeSlot = slot<EventEnvelope<*>>()

        every { repository.findByIdForUpdate(accountId) } returns account
        every { repository.updateStatus(accountId, AccountStatus.SUSPENDED) } just runs
        every { refreshTokens.revokeAllForUser(accountId, fixedNow) } just runs
        every { publisher.publish(capture(envelopeSlot)) } just runs

        val useCase = UpdateAccountStatusUseCase(repository, publisher, refreshTokens, fixedClock)

        useCase.execute(accountId, AccountStatus.SUSPENDED)

        verify(exactly = 1) { repository.findByIdForUpdate(accountId) }
        verify(exactly = 1) { repository.updateStatus(accountId, AccountStatus.SUSPENDED) }
        verify(exactly = 1) { refreshTokens.revokeAllForUser(accountId, fixedNow) }
        verify(exactly = 1) { publisher.publish(any()) }

        val envelope = envelopeSlot.captured
        assertEquals("user.status.changed", envelope.eventType)
        assertEquals("identity-service", envelope.source)

        val payload = envelope.payload as UserStatusChangedPayload
        assertEquals(accountId.value, payload.userId)
        assertEquals(AccountStatus.ACTIVE.name, payload.oldStatus)
        assertEquals(AccountStatus.SUSPENDED.name, payload.newStatus)
    }

    @Test
    fun archivesAccountAndRevokesAllRefreshTokens() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000112"))
        val account = userAccount(accountId, "student@example.com", "stored-hash", UserRole.STUDENT, AccountStatus.ACTIVE)
        val repository = mockk<UserAccountRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByIdForUpdate(accountId) } returns account
        every { repository.updateStatus(accountId, AccountStatus.ARCHIVED) } just runs
        every { refreshTokens.revokeAllForUser(accountId, fixedNow) } just runs
        every { publisher.publish(any()) } just runs

        val useCase = UpdateAccountStatusUseCase(repository, publisher, refreshTokens, fixedClock)

        useCase.execute(accountId, AccountStatus.ARCHIVED)

        verify(exactly = 1) { refreshTokens.revokeAllForUser(accountId, fixedNow) }
    }

    @Test
    fun reactivatingAccountDoesNotRevokeOrRestoreRefreshTokens() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000113"))
        val account = userAccount(accountId, "student@example.com", "stored-hash", UserRole.STUDENT, AccountStatus.SUSPENDED)
        val repository = mockk<UserAccountRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByIdForUpdate(accountId) } returns account
        every { repository.updateStatus(accountId, AccountStatus.ACTIVE) } just runs
        every { publisher.publish(any()) } just runs

        val useCase = UpdateAccountStatusUseCase(repository, publisher, refreshTokens, fixedClock)

        useCase.execute(accountId, AccountStatus.ACTIVE)

        verify(exactly = 0) { refreshTokens.revokeAllForUser(any(), any()) }
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun throwsUserNotFoundWhenUpdatingUnknownAccount() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000222"))
        val repository = mockk<UserAccountRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByIdForUpdate(accountId) } returns null

        val useCase = UpdateAccountStatusUseCase(repository, publisher, refreshTokens, fixedClock)

        assertThrows<UserNotFoundException> {
            useCase.execute(accountId, AccountStatus.ARCHIVED)
        }

        verify(exactly = 1) { repository.findByIdForUpdate(accountId) }
        verify(exactly = 0) { repository.updateStatus(any(), any()) }
        verify(exactly = 0) { refreshTokens.revokeAllForUser(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun returnsAccessAndRefreshTokensAndDeletesExpiredRowsWhenCredentialsAreValid() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000333"))
        val account = userAccount(accountId, "admin@example.com", "stored-hash", UserRole.ADMIN, AccountStatus.ACTIVE)
        val repository = mockk<UserAccountRepository>()
        val hasher = mockk<PasswordHasher>()
        val issuer = mockk<TokenIssuer>()
        val refreshTokens = mockk<RefreshTokenRepository>()
        val savedSlot = slot<RefreshToken>()
        val lifetime = Duration.ofHours(12)

        every { repository.findByEmail(account.email) } returns account
        every { hasher.matches("raw-password", account.passwordHash) } returns true
        every { repository.findByIdForUpdate(accountId) } returns account
        every { issuer.issue(account.id, account.role) } returns "jwt-token"
        every { refreshTokens.deleteExpiredForUser(accountId, fixedNow) } just runs
        every { refreshTokens.save(capture(savedSlot)) } answers { firstArg() }

        val useCase =
            AuthenticateUserUseCase(
                userAccountRepository = repository,
                passwordHasher = hasher,
                tokenIssuer = issuer,
                refreshTokenRepository = refreshTokens,
                refreshTokenLifetime = lifetime,
                clock = fixedClock,
                tokenGenerator = { "raw-refresh-token" },
            )

        val result = useCase.execute(account.email, "raw-password")

        assertEquals("jwt-token", result.accessToken)
        assertEquals("raw-refresh-token", result.refreshToken)
        assertEquals(fixedNow.plus(lifetime), result.refreshTokenExpiresAt)

        verify(exactly = 1) { repository.findByEmail(account.email) }
        verify(exactly = 1) { hasher.matches("raw-password", account.passwordHash) }
        verify(exactly = 1) { repository.findByIdForUpdate(accountId) }
        verify(exactly = 1) { refreshTokens.deleteExpiredForUser(accountId, fixedNow) }
        verify(exactly = 1) { refreshTokens.save(any()) }
        verify(exactly = 1) { issuer.issue(account.id, account.role) }

        val saved = savedSlot.captured
        assertEquals(accountId, saved.userId)
        assertEquals(RefreshTokenCodec.sha256Hex("raw-refresh-token"), saved.tokenHash)
        assertEquals(fixedNow.plus(lifetime), saved.expiresAt)
    }

    @Test
    fun throwsInvalidCredentialsWhenEmailDoesNotExist() {
        val repository = mockk<UserAccountRepository>()
        val hasher = mockk<PasswordHasher>()
        val issuer = mockk<TokenIssuer>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByEmail("missing@example.com") } returns null

        val useCase = AuthenticateUserUseCase(repository, hasher, issuer, refreshTokens, clock = fixedClock)

        assertThrows<InvalidCredentialsException> {
            useCase.execute("missing@example.com", "raw-password")
        }

        verify(exactly = 1) { repository.findByEmail("missing@example.com") }
        verify(exactly = 0) { repository.findByIdForUpdate(any()) }
        verify(exactly = 0) { hasher.matches(any(), any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
        verify(exactly = 0) { refreshTokens.save(any()) }
    }

    @Test
    fun throwsInvalidCredentialsWhenPasswordDoesNotMatch() {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000444"))
        val account = userAccount(accountId, "instructor@example.com", "stored-hash", UserRole.INSTRUCTOR, AccountStatus.ACTIVE)
        val repository = mockk<UserAccountRepository>()
        val hasher = mockk<PasswordHasher>()
        val issuer = mockk<TokenIssuer>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByEmail(account.email) } returns account
        every { hasher.matches("wrong-password", account.passwordHash) } returns false

        val useCase = AuthenticateUserUseCase(repository, hasher, issuer, refreshTokens, clock = fixedClock)

        assertThrows<InvalidCredentialsException> {
            useCase.execute(account.email, "wrong-password")
        }

        verify(exactly = 1) { repository.findByEmail(account.email) }
        verify(exactly = 1) { hasher.matches("wrong-password", account.passwordHash) }
        verify(exactly = 0) { repository.findByIdForUpdate(any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
        verify(exactly = 0) { refreshTokens.save(any()) }
    }

    @Test
    fun throwsInvalidCredentialsAndIssuesNoTokenWhenAccountIsSuspended() {
        assertInactiveAccountIsDenied(AccountStatus.SUSPENDED)
    }

    @Test
    fun throwsInvalidCredentialsAndIssuesNoTokenWhenAccountIsArchived() {
        assertInactiveAccountIsDenied(AccountStatus.ARCHIVED)
    }

    // Password is still verified so an inactive account follows the wrong-password path.
    private fun assertInactiveAccountIsDenied(status: AccountStatus) {
        val accountId = UserId(UUID.fromString("00000000-0000-0000-0000-000000000555"))
        val account = userAccount(accountId, "inactive@example.com", "stored-hash", UserRole.STUDENT, status)
        val repository = mockk<UserAccountRepository>()
        val hasher = mockk<PasswordHasher>()
        val issuer = mockk<TokenIssuer>()
        val refreshTokens = mockk<RefreshTokenRepository>()

        every { repository.findByEmail(account.email) } returns account
        every { hasher.matches("raw-password", account.passwordHash) } returns true
        every { repository.findByIdForUpdate(accountId) } returns account

        val useCase = AuthenticateUserUseCase(repository, hasher, issuer, refreshTokens, clock = fixedClock)

        assertThrows<InvalidCredentialsException> {
            useCase.execute(account.email, "raw-password")
        }

        verify(exactly = 1) { repository.findByEmail(account.email) }
        verify(exactly = 1) { hasher.matches("raw-password", account.passwordHash) }
        verify(exactly = 1) { repository.findByIdForUpdate(accountId) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
        verify(exactly = 0) { refreshTokens.save(any()) }
    }

    private fun userAccount(
        id: UserId,
        email: String,
        passwordHash: String,
        role: UserRole,
        status: AccountStatus,
    ) = UserAccount(
        id = id,
        email = email,
        passwordHash = passwordHash,
        role = role,
        status = status,
        createdAt = Instant.parse("2026-01-01T00:00:00Z"),
    )
}
