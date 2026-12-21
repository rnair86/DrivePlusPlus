package org.rnair.driveplusplus.userservice.application.services

import org.rnair.driveplusplus.userservice.core.exceptions.MAX_PASSWORD_LENGTH
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Instant
import java.util.Optional
import java.util.UUID

enum class BootstrapOutcome {
    CREATED,
    ALREADY_PROVISIONED,
    MISSING_CREDENTIALS,
}

/**
 * Creates the first admin on an empty database from deployment-supplied credentials
 * (env vars DPP_BOOTSTRAP_ADMIN_EMAIL and DPP_BOOTSTRAP_ADMIN_PASSWORD).
 */
class UserBootstrapService(
    private val userAccountRepository: UserAccountRepository,
    private val passwordHasher: PasswordHasher,
    private val adminEmail: Optional<String>,
    private val adminPassword: Optional<String>,
) {
    fun execute(): BootstrapOutcome {
        // Replicas starting together queue here, so only one sees an empty table
        userAccountRepository.acquireBootstrapLock()
        if (userAccountRepository.getCount() > 0L) return BootstrapOutcome.ALREADY_PROVISIONED

        val email = adminEmail.orElse("")
        val password = adminPassword.orElse("")
        if (email.isBlank() || password.isBlank()) return BootstrapOutcome.MISSING_CREDENTIALS
        // Never provision an admin whose password login would reject
        if (password.length > MAX_PASSWORD_LENGTH) return BootstrapOutcome.MISSING_CREDENTIALS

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
        return BootstrapOutcome.CREATED
    }
}
