package org.rnair.driveplusplus.userservice.application.services

import io.quarkus.logging.Log
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Instant
import java.util.Optional
import java.util.UUID

/**
 * Creates the first admin on an empty database from deployment-supplied credentials
 * (env vars DPP_BOOTSTRAP_ADMIN_EMAIL and DPP_BOOTSTRAP_ADMIN_PASSWORD).
 */
@ApplicationScoped
class UserBootstrapService(
    private val userAccountRepository: UserAccountRepository,
    private val passwordHasher: PasswordHasher,
    @ConfigProperty(name = "dpp.bootstrap.admin.email") private val adminEmail: Optional<String>,
    @ConfigProperty(name = "dpp.bootstrap.admin.password") private val adminPassword: Optional<String>,
) {
    @Transactional
    fun onStart(
        @Observes e: StartupEvent,
    ) {
        // Replicas starting together queue here, so only one sees an empty table
        userAccountRepository.acquireBootstrapLock()
        if (userAccountRepository.getCount() > 0L) return

        val email = adminEmail.orElse("")
        val password = adminPassword.orElse("")
        if (email.isBlank() || password.isBlank()) {
            Log.warn(
                "No admin created: set dpp.bootstrap.admin.email and dpp.bootstrap.admin.password " +
                    "(DPP_BOOTSTRAP_ADMIN_EMAIL, DPP_BOOTSTRAP_ADMIN_PASSWORD) to provision the first admin",
            )
            return
        }

        userAccountRepository.save(
            UserAccount(
                UserId(UUID.randomUUID()),
                email,
                passwordHasher.hash(password),
                UserRole.ADMIN,
                AccountStatus.ACTIVE,
                Instant.now(),
            ),
        )
        Log.info("Bootstrap admin created")
    }
}
