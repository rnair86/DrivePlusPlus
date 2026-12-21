package org.rnair.driveplusplus.userservice.application.services

import io.mockk.every
import io.mockk.mockk
import io.quarkus.runtime.StartupEvent
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUserUseCase
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UserBootstrapAdapter

/** Runs the real bootstrap, repository and password hasher against PostgreSQL. Every test rolls back. */
@QuarkusTest
class BootstrapAdminLoginTest {
    @Inject
    lateinit var repository: UserAccountRepository

    @Inject
    lateinit var hasher: PasswordHasher

    @Inject
    lateinit var refreshTokenRepository: RefreshTokenRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var bootstrapAdapter: UserBootstrapAdapter

    private val email = "bootstrap-admin@example.com"
    private val password = "bootstrap-password"

    // Token signing needs the gitignored private key, so the issuer is stubbed
    private val authenticate by lazy {
        AuthenticateUserUseCase(
            repository,
            hasher,
            mockk<TokenIssuer> { every { issue(any(), any()) } returns "jwt" },
            refreshTokenRepository,
        )
    }

    private fun emptyAccountTables() {
        listOf("instructor_specialties", "instructor_profiles", "student_profiles", "refresh_tokens", "user_accounts")
            .forEach { entityManager.createNativeQuery("delete from $it").executeUpdate() }
    }

    @Test
    @TestTransaction
    fun emptyDatabaseGetsOneActiveAdminThatCanSignInWithTheSuppliedCredentials() {
        emptyAccountTables()

        // Through the CDI observer adapter (its @Transactional joins the test transaction).
        bootstrapAdapter.onStart(StartupEvent())

        assertEquals(1L, repository.getCount())
        assertEquals(UserRole.ADMIN, repository.findByEmail(email)?.role)
        assertEquals("jwt", authenticate.execute(email, password).accessToken)
        assertThrows<InvalidCredentialsException> { authenticate.execute(email, "wrong-password") }
    }

    @Test
    @TestTransaction
    fun restartingLeavesTheSingleBootstrapAccount() {
        emptyAccountTables()

        bootstrapAdapter.onStart(StartupEvent())
        bootstrapAdapter.onStart(StartupEvent())

        assertEquals(1L, repository.getCount())
    }
}
