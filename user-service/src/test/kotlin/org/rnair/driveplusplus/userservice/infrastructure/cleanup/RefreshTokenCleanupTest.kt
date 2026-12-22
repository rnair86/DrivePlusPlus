package org.rnair.driveplusplus.userservice.infrastructure.cleanup

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.runtime.StartupEvent
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshToken
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.infrastructure.repository.PanacheRefreshTokenRepository
import org.rnair.driveplusplus.userservice.infrastructure.repository.PanacheUserAccountRepository
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
class RefreshTokenCleanupTest {
    @Inject
    lateinit var userRepo: PanacheUserAccountRepository

    @Inject
    lateinit var tokenRepo: PanacheRefreshTokenRepository

    private val createdUsers = mutableListOf<UserId>()

    @AfterEach
    fun deleteCreatedRows() {
        val ids = createdUsers.toList()
        createdUsers.clear()
        if (ids.isEmpty()) return
        QuarkusTransaction.requiringNew().run {
            val em = tokenRepo.getEntityManager()
            ids.forEach { id ->
                em
                    .createNativeQuery("delete from refresh_tokens where user_id = ?1")
                    .setParameter(1, id.value)
                    .executeUpdate()
                em
                    .createNativeQuery("delete from user_accounts where id = ?1")
                    .setParameter(1, id.value)
                    .executeUpdate()
            }
        }
    }

    private fun createUser(status: AccountStatus = AccountStatus.ACTIVE): UserId {
        val id = UserId(UUID.randomUUID())
        userRepo.save(
            UserAccount(
                id = id,
                email = "cleanup-${id.value}@example.com",
                passwordHash = "hash",
                role = UserRole.STUDENT,
                status = status,
                createdAt = Instant.now(),
            ),
        )
        createdUsers += id
        return id
    }

    private fun newToken(
        userId: UserId,
        expiresAt: Instant,
        replacedAt: Instant? = null,
        revokedAt: Instant? = null,
    ) = RefreshToken(
        id = UUID.randomUUID(),
        userId = userId,
        familyId = UUID.randomUUID(),
        tokenHash = RefreshTokenCodec.sha256Hex(UUID.randomUUID().toString()),
        expiresAt = expiresAt,
        replacedAt = replacedAt,
        revokedAt = revokedAt,
    )

    private fun read(id: UUID) = QuarkusTransaction.requiringNew().call { tokenRepo.findTokenById(id) }

    @Test
    fun multiBatchPurgeDeletesExpiredRowsAcrossUsersAndReturnsTotal() {
        val now = Instant.now()
        val expiredIds = mutableListOf<UUID>()
        val keptIds = mutableListOf<UUID>()
        QuarkusTransaction.requiringNew().run {
            listOf(AccountStatus.ACTIVE, AccountStatus.SUSPENDED, AccountStatus.ARCHIVED).forEach { status ->
                val userId = createUser(status)
                repeat(2) { expiredIds += tokenRepo.save(newToken(userId, now.minusSeconds(60))).id }
                keptIds += tokenRepo.save(newToken(userId, now.plusSeconds(300))).id
            }
            keptIds +=
                tokenRepo
                    .save(
                        newToken(createUser(), now.plusSeconds(300), replacedAt = now),
                    ).id
            keptIds +=
                tokenRepo
                    .save(
                        newToken(createUser(), now.plusSeconds(300), revokedAt = now),
                    ).id
        }

        assertEquals(6, RefreshTokenCleanup(tokenRepo, 2).purge(now), "all expired rows go across bounded transactions")

        expiredIds.forEach { assertNull(read(it)) }
        keptIds.forEach { assertNotNull(read(it)) }
    }

    /** Fails the first purges, then delegates to the real repository. */
    private class FlakyRepository(
        private val real: RefreshTokenRepository,
        var failures: Int = 1,
    ) : RefreshTokenRepository by real {
        var calls = 0

        override fun deleteExpiredBatch(
            cutoff: Instant,
            batchSize: Int,
        ): Int {
            calls++
            if (failures > 0) {
                failures--
                throw IllegalStateException("transient failure")
            }
            return real.deleteExpiredBatch(cutoff, batchSize)
        }
    }

    @Test
    fun schedulerRunsPurgeOnItsOwnThreadAndSurvivesTransientFailures() {
        val now = Instant.now()
        val expiredId =
            QuarkusTransaction.requiringNew().call {
                tokenRepo.save(newToken(createUser(), now.minusSeconds(60))).id
            }
        val flaky = FlakyRepository(tokenRepo, failures = 2)
        val scheduler =
            RefreshTokenCleanupScheduler(RefreshTokenCleanup(flaky, 10), true, Duration.ofMillis(50))
        scheduler.start()
        try {
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline && read(expiredId) != null) Thread.sleep(100)
            assertNull(read(expiredId))
            assertTrue(flaky.calls >= 3, "a failed tick must not cancel later ticks")
        } finally {
            scheduler.stop()
        }
    }

    @Test
    fun disabledSchedulerDoesNotStartPurgeThread() {
        val now = Instant.now()
        val expiredId =
            QuarkusTransaction.requiringNew().call {
                tokenRepo.save(newToken(createUser(), now.minusSeconds(60))).id
            }
        val scheduler =
            RefreshTokenCleanupScheduler(RefreshTokenCleanup(tokenRepo, 10), false, Duration.ofMillis(50))
        scheduler.onStart(StartupEvent())
        try {
            Thread.sleep(300)
            assertNotNull(read(expiredId), "no purge thread may run when disabled")
        } finally {
            scheduler.stop()
        }
    }

    @Test
    fun rejectsNonPositiveBatchSize() {
        assertThrows<IllegalArgumentException> { RefreshTokenCleanup(tokenRepo, 0) }
        assertThrows<IllegalArgumentException> { RefreshTokenCleanup(tokenRepo, -1) }
    }

    @Test
    fun schedulerRejectsNonPositiveInterval() {
        assertThrows<IllegalArgumentException> {
            RefreshTokenCleanupScheduler(RefreshTokenCleanup(tokenRepo, 10), true, Duration.ZERO).start()
        }
        assertThrows<IllegalArgumentException> {
            RefreshTokenCleanupScheduler(RefreshTokenCleanup(tokenRepo, 10), true, Duration.ofSeconds(-1)).start()
        }
    }

    @Test
    fun lockedExpiredRowsAreSkippedAndGoOnTheNextRun() {
        val now = Instant.now()
        val ids =
            QuarkusTransaction.requiringNew().call {
                val userId = createUser()
                listOf(
                    tokenRepo.save(newToken(userId, now.minusSeconds(60))).id,
                    tokenRepo.save(newToken(userId, now.minusSeconds(60))).id,
                )
            }
        val locked = ids[0]
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Executors.newSingleThreadExecutor()
        val held =
            holder.submit {
                QuarkusTransaction.requiringNew().run {
                    tokenRepo
                        .getEntityManager()
                        .createNativeQuery("select id from refresh_tokens where id = ?1 for update")
                        .setParameter(1, locked)
                        .resultList
                    holding.countDown()
                    release.await(30, TimeUnit.SECONDS)
                }
            }
        try {
            assertTrue(holding.await(10, TimeUnit.SECONDS))
            assertEquals(1, RefreshTokenCleanup(tokenRepo, 10).purge(now), "the locked row is skipped, not waited for")
            assertNotNull(read(locked))
        } finally {
            release.countDown()
            held.get(30, TimeUnit.SECONDS)
            holder.shutdown()
        }
        assertEquals(1, RefreshTokenCleanup(tokenRepo, 10).purge(now), "the released row goes on the next run")
        assertNull(read(locked))
    }

    @Test
    fun purgeWithOnlyUnexpiredRowsDeletesNothing() {
        val now = Instant.now()
        val kept =
            QuarkusTransaction.requiringNew().call {
                val userId = createUser()
                listOf(
                    tokenRepo.save(newToken(userId, now.plusSeconds(300))).id,
                    tokenRepo.save(newToken(userId, now.plusSeconds(300), replacedAt = now)).id,
                    tokenRepo.save(newToken(userId, now.plusSeconds(300), revokedAt = now)).id,
                )
            }

        assertEquals(0, RefreshTokenCleanup(tokenRepo, 2).purge(now))

        kept.forEach { assertNotNull(read(it)) }
    }
}
