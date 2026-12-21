package org.rnair.driveplusplus.userservice.application.usecase

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class SessionUseCasesTest {
    private val fixedNow = Instant.parse("2026-12-21T06:00:00Z")
    private val fixedClock = Clock.fixed(fixedNow, ZoneOffset.UTC)
    private val userId = UserId(UUID.fromString("00000000-0000-0000-0000-000000001001"))
    private val familyId = UUID.fromString("00000000-0000-0000-0000-000000002001")
    private val expiresAt = fixedNow.plusSeconds(3600)

    private fun account(status: AccountStatus = AccountStatus.ACTIVE) =
        UserAccount(
            id = userId,
            email = "staff@example.com",
            passwordHash = "hash",
            role = UserRole.ADMIN,
            status = status,
            createdAt = fixedNow.minusSeconds(86400),
        )

    private fun storedToken(
        rawToken: String = "old-token",
        replacedAt: Instant? = null,
        revokedAt: Instant? = null,
        tokenExpiresAt: Instant = expiresAt,
    ) = RefreshToken(
        id = UUID.fromString("00000000-0000-0000-0000-000000003001"),
        userId = userId,
        familyId = familyId,
        tokenHash = RefreshTokenCodec.sha256Hex(rawToken),
        expiresAt = tokenExpiresAt,
        replacedAt = replacedAt,
        revokedAt = revokedAt,
    )

    @Test
    fun refreshRotatesValidTokenKeepingSameFamilyAndExpiry() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()
        val savedSlot = slot<RefreshToken>()
        val existing = storedToken("old-token")

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account()
        every { tokens.claimForReplacement(existing.id, fixedNow) } returns true
        every { tokens.save(capture(savedSlot)) } answers { firstArg() }
        every { issuer.issue(userId, UserRole.ADMIN) } returns "new-jwt"

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock, tokenGenerator = { "new-token" })

        val result = useCase.execute("old-token")

        assertEquals(RefreshResult.Refreshed("new-jwt", "new-token", expiresAt), result)
        assertEquals(familyId, savedSlot.captured.familyId)
        assertEquals(expiresAt, savedSlot.captured.expiresAt)
        assertEquals(RefreshTokenCodec.sha256Hex("new-token"), savedSlot.captured.tokenHash)
        verify(exactly = 0) { tokens.revokeFamily(any(), any()) }
    }

    @Test
    fun refreshReturnsUnauthorizedWhenTokenHashIsUnknown() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()

        every { tokens.findByTokenHash(RefreshTokenCodec.sha256Hex("unknown")) } returns null

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock)

        assertEquals(RefreshResult.Unauthorized, useCase.execute("unknown"))
        verify(exactly = 0) { users.findByIdForUpdate(any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
    }

    @Test
    fun refreshRevokesWholeFamilyAndReturnsUnauthorizedOnReplayOfReplacedToken() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()
        val existing = storedToken("replayed-token")

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account()
        every { tokens.claimForReplacement(existing.id, fixedNow) } returns false
        every { tokens.findTokenById(existing.id) } returns existing.copy(replacedAt = fixedNow.minusSeconds(10))
        every { tokens.revokeFamily(familyId, fixedNow) } just runs

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock)

        assertEquals(RefreshResult.Unauthorized, useCase.execute("replayed-token"))
        verify(exactly = 1) { tokens.revokeFamily(familyId, fixedNow) }
        verify(exactly = 0) { tokens.save(any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
    }

    @Test
    fun refreshReturnsUnauthorizedWithoutRevokingFamilyWhenTokenIsExpired() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()
        val existing = storedToken("expired-token", tokenExpiresAt = fixedNow.minusSeconds(1))

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account()
        every { tokens.claimForReplacement(existing.id, fixedNow) } returns false
        every { tokens.findTokenById(existing.id) } returns existing

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock)

        assertEquals(RefreshResult.Unauthorized, useCase.execute("expired-token"))
        verify(exactly = 0) { tokens.revokeFamily(any(), any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
    }

    @Test
    fun refreshReturnsUnauthorizedWithoutRevokingFamilyWhenTokenIsAlreadyRevoked() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()
        val existing = storedToken("revoked-token", revokedAt = fixedNow.minusSeconds(5))

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account()
        every { tokens.claimForReplacement(existing.id, fixedNow) } returns false
        every { tokens.findTokenById(existing.id) } returns existing

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock)

        assertEquals(RefreshResult.Unauthorized, useCase.execute("revoked-token"))
        verify(exactly = 0) { tokens.revokeFamily(any(), any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
    }

    @Test
    fun refreshRevokesFamilyAndReturnsUnauthorizedWithoutClaimingWhenAccountIsNotActive() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val issuer = mockk<TokenIssuer>()
        val existing = storedToken("valid-token")

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account(AccountStatus.SUSPENDED)
        every { tokens.revokeFamily(familyId, fixedNow) } just runs

        val useCase = RefreshSessionUseCase(users, tokens, issuer, fixedClock)

        assertEquals(RefreshResult.Unauthorized, useCase.execute("valid-token"))
        verify(exactly = 0) { tokens.claimForReplacement(any(), any()) }
        verify(exactly = 1) { tokens.revokeFamily(familyId, fixedNow) }
        verify(exactly = 0) { tokens.save(any()) }
        verify(exactly = 0) { issuer.issue(any(), any()) }
    }

    @Test
    fun logoutLocksUserAndRevokesPresentedTokenFamily() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()
        val existing = storedToken("active-token")

        every { tokens.findByTokenHash(existing.tokenHash) } returns existing
        every { users.findByIdForUpdate(userId) } returns account()
        every { tokens.revokeFamily(familyId, fixedNow) } just runs

        val useCase = LogoutSessionUseCase(users, tokens, fixedClock)

        useCase.execute("active-token")

        verify(exactly = 1) { users.findByIdForUpdate(userId) }
        verify(exactly = 1) { tokens.revokeFamily(familyId, fixedNow) }
    }

    @Test
    fun logoutIsNoOpWhenTokenIsUnknown() {
        val users = mockk<UserAccountRepository>()
        val tokens = mockk<RefreshTokenRepository>()

        every { tokens.findByTokenHash(RefreshTokenCodec.sha256Hex("unknown")) } returns null

        val useCase = LogoutSessionUseCase(users, tokens, fixedClock)

        useCase.execute("unknown")

        verify(exactly = 0) { users.findByIdForUpdate(any()) }
        verify(exactly = 0) { tokens.revokeFamily(any(), any()) }
    }
}
