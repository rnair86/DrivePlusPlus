package org.rnair.driveplusplus.userservice.application.services

import io.quarkus.runtime.StartupEvent
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUserUseCase
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

/** Runs the real bootstrap and sign-in against PostgreSQL. Every test rolls back. */
@QuarkusTest
class BootstrapAdminLoginTest {
    @Inject
    lateinit var bootstrap: UserBootstrapService

    @Inject
    lateinit var authenticate: AuthenticateUserUseCase

    @Inject
    lateinit var repository: UserAccountRepository

    @Inject
    lateinit var entityManager: EntityManager

    @ConfigProperty(name = "dpp.bootstrap.admin.email")
    lateinit var email: String

    @ConfigProperty(name = "dpp.bootstrap.admin.password")
    lateinit var password: String

    private fun emptyAccountTables() {
        listOf("instructor_specialties", "instructor_profiles", "student_profiles", "user_accounts")
            .forEach { entityManager.createNativeQuery("delete from $it").executeUpdate() }
    }

    @Test
    @TestTransaction
    fun emptyDatabaseGetsOneActiveAdminThatCanSignInWithTheSuppliedCredentials() {
        emptyAccountTables()

        bootstrap.onStart(StartupEvent())

        assertEquals(1L, repository.getCount())
        assertEquals(UserRole.ADMIN, repository.findByEmail(email)?.role)
        assertTrue(authenticate.execute(email, password).isNotBlank())
        assertThrows<InvalidCredentialsException> { authenticate.execute(email, "wrong-password") }
    }

    @Test
    @TestTransaction
    fun restartingLeavesTheSingleBootstrapAccount() {
        emptyAccountTables()

        bootstrap.onStart(StartupEvent())
        bootstrap.onStart(StartupEvent())

        assertEquals(1L, repository.getCount())
    }
}
