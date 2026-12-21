package org.rnair.driveplusplus.userservice.infrastructure.repository

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@QuarkusTest
class PanacheRefreshTokenRepositoryTest {
    @Inject
    lateinit var userRepo: PanacheUserAccountRepository

    @Inject
    lateinit var tokenRepo: PanacheRefreshTokenRepository

    private fun createUser(): UserId {
        val id = UserId(UUID.randomUUID())
        userRepo.save(
            UserAccount(
                id = id,
                email = "rt-${id.value}@example.com",
                passwordHash = "hash",
                role = UserRole.STUDENT,
                status = AccountStatus.ACTIVE,
                createdAt = Instant.now(),
            ),
        )
        return id
    }

    private fun newToken(
        userId: UserId,
        familyId: UUID = UUID.randomUUID(),
        expiresAt: Instant = Instant.now().plusSeconds(3600),
        replacedAt: Instant? = null,
        revokedAt: Instant? = null,
    ) = RefreshToken(
        id = UUID.randomUUID(),
        userId = userId,
        familyId = familyId,
        tokenHash = RefreshTokenCodec.sha256Hex(UUID.randomUUID().toString()),
        expiresAt = expiresAt,
        replacedAt = replacedAt,
        revokedAt = revokedAt,
    )

    @Test
    @TestTransaction
    fun savesAndFindsRefreshTokenByHash() {
        val userId = createUser()
        val token = newToken(userId)

        tokenRepo.save(token)
        tokenRepo.flush()
        tokenRepo.getEntityManager().clear()

        val found = tokenRepo.findByTokenHash(token.tokenHash)
        assertNotNull(found)
        assertEquals(token.id, found!!.id)
        assertEquals(userId, found.userId)
        assertEquals(token.familyId, found.familyId)
        assertEquals(token.tokenHash, found.tokenHash)
        assertNull(found.replacedAt)
        assertNull(found.revokedAt)
    }

    @Test
    @TestTransaction
    fun claimForReplacementSucceedsOnceAndRejectsExpiredOrRevoked() {
        val userId = createUser()
        val now = Instant.now()
        val valid = tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300)))
        val expiresNow = tokenRepo.save(newToken(userId, expiresAt = now))
        val expired = tokenRepo.save(newToken(userId, expiresAt = now.minusSeconds(1)))
        val revoked = tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300), revokedAt = now.minusSeconds(5)))
        tokenRepo.flush()

        assertTrue(tokenRepo.claimForReplacement(valid.id, now))
        assertFalse(tokenRepo.claimForReplacement(valid.id, now))
        assertFalse(tokenRepo.claimForReplacement(expiresNow.id, now))
        assertFalse(tokenRepo.claimForReplacement(expired.id, now))
        assertFalse(tokenRepo.claimForReplacement(revoked.id, now))
    }

    @Test
    @TestTransaction
    fun findByIdBypassesStaleL1CacheAfterConditionalClaim() {
        val userId = createUser()
        val now = Instant.now()
        val token = tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300)))
        tokenRepo.flush()

        // Populate L1 cache with replacedAt = null
        val cached = tokenRepo.findByTokenHash(token.tokenHash)
        assertNull(cached!!.replacedAt)

        assertTrue(tokenRepo.claimForReplacement(token.id, now))

        val fresh = tokenRepo.findTokenById(token.id)
        assertNotNull(fresh!!.replacedAt)
    }

    @Test
    @TestTransaction
    fun revokeFamilyAndRevokeAllForUserAndDeleteExpired() {
        val user1 = createUser()
        val user2 = createUser()
        val familyA = UUID.randomUUID()
        val familyB = UUID.randomUUID()
        val now = Instant.now()

        val tA1 = tokenRepo.save(newToken(user1, familyId = familyA, expiresAt = now.plusSeconds(300)))
        val tB1 = tokenRepo.save(newToken(user1, familyId = familyB, expiresAt = now.plusSeconds(300)))
        val tExpired = tokenRepo.save(newToken(user1, familyId = familyB, expiresAt = now.minusSeconds(10)))
        val tOtherUser = tokenRepo.save(newToken(user2, expiresAt = now.plusSeconds(300)))
        val tOtherUserExpired = tokenRepo.save(newToken(user2, expiresAt = now.minusSeconds(10)))
        tokenRepo.flush()

        tokenRepo.revokeFamily(familyA, now)
        assertNotNull(tokenRepo.findTokenById(tA1.id)!!.revokedAt)
        assertNull(tokenRepo.findTokenById(tB1.id)!!.revokedAt)
        assertNull(tokenRepo.findTokenById(tOtherUser.id)!!.revokedAt)

        tokenRepo.revokeAllForUser(user1, now)
        assertNotNull(tokenRepo.findTokenById(tB1.id)!!.revokedAt)
        assertNull(tokenRepo.findTokenById(tOtherUser.id)!!.revokedAt)

        tokenRepo.deleteExpiredForUser(user1, now)
        assertNull(tokenRepo.findTokenById(tExpired.id))
        assertNotNull(tokenRepo.findTokenById(tB1.id))
        assertNotNull(tokenRepo.findTokenById(tOtherUserExpired.id))
    }

    @Test
    @TestTransaction
    fun deleteExpiredBatchHonoursLimitAndCutoffBoundary() {
        val userId = createUser()
        val now = Instant.now()
        val expiredIds = (1..3).map { tokenRepo.save(newToken(userId, expiresAt = now.minusSeconds(60))).id }
        val boundary = tokenRepo.save(newToken(userId, expiresAt = now))
        val fresh = tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300)))
        tokenRepo.flush()

        assertEquals(2, tokenRepo.deleteExpiredBatch(now, 2))
        assertEquals(2, tokenRepo.deleteExpiredBatch(now, 2), "a row with expires_at == cutoff counts as expired")
        assertEquals(0, tokenRepo.deleteExpiredBatch(now, 2))

        expiredIds.forEach { assertNull(tokenRepo.findTokenById(it)) }
        assertNull(tokenRepo.findTokenById(boundary.id))
        assertNotNull(tokenRepo.findTokenById(fresh.id))
    }

    @Test
    @TestTransaction
    fun deleteExpiredBatchKeepsUnexpiredReplacedAndRevokedRows() {
        val userId = createUser()
        val now = Instant.now()
        val replacedExpired =
            tokenRepo.save(newToken(userId, expiresAt = now.minusSeconds(60), replacedAt = now.minusSeconds(30)))
        val replacedFresh =
            tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300), replacedAt = now))
        val revokedFresh =
            tokenRepo.save(newToken(userId, expiresAt = now.plusSeconds(300), revokedAt = now))
        tokenRepo.flush()

        assertEquals(1, tokenRepo.deleteExpiredBatch(now, 100))

        assertNull(tokenRepo.findTokenById(replacedExpired.id))
        assertNotNull(tokenRepo.findTokenById(replacedFresh.id), "unexpired replaced rows back replay detection")
        assertNotNull(tokenRepo.findTokenById(revokedFresh.id))
    }

    @Test
    fun lockingUserReadsBlockConcurrentTransactionUntilRelease() {
        val userId =
            QuarkusTransaction.requiringNew().call {
                createUser()
            }
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val first =
                CompletableFuture.runAsync {
                    QuarkusTransaction.requiringNew().run {
                        assertNotNull(userRepo.findByIdForUpdate(userId))
                        holding.countDown()
                        release.await()
                    }
                }
            assertTrue(holding.await(5, TimeUnit.SECONDS))

            val second =
                CompletableFuture.runAsync {
                    QuarkusTransaction.requiringNew().run {
                        assertNotNull(userRepo.findByIdForUpdate(userId))
                    }
                }
            Thread.sleep(150)
            assertFalse(second.isDone, "second transaction should wait for FOR UPDATE row lock")

            release.countDown()
            first.get(5, TimeUnit.SECONDS)
            second.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            QuarkusTransaction.requiringNew().run {
                userRepo
                    .getEntityManager()
                    .createNativeQuery("delete from user_accounts where id = ?1")
                    .setParameter(1, userId.value)
                    .executeUpdate()
            }
        }
    }
}
