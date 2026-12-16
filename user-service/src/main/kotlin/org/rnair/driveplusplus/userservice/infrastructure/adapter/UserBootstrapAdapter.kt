package org.rnair.driveplusplus.userservice.infrastructure.adapter

import io.quarkus.logging.Log
import io.quarkus.runtime.StartupEvent
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.event.Observes
import jakarta.transaction.Transactional
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.userservice.application.services.BootstrapOutcome
import org.rnair.driveplusplus.userservice.application.services.UserBootstrapService
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.util.Optional

@ApplicationScoped
class UserBootstrapAdapter(
    userAccountRepository: UserAccountRepository,
    passwordHasher: PasswordHasher,
    @ConfigProperty(name = "dpp.bootstrap.admin.email") adminEmail: Optional<String>,
    @ConfigProperty(name = "dpp.bootstrap.admin.password") adminPassword: Optional<String>,
) {
    private val delegate = UserBootstrapService(userAccountRepository, passwordHasher, adminEmail, adminPassword)

    @Transactional
    fun onStart(
        @Observes e: StartupEvent,
    ) {
        when (delegate.execute()) {
            BootstrapOutcome.CREATED -> {
                Log.info("Bootstrap admin created")
            }

            BootstrapOutcome.MISSING_CREDENTIALS -> {
                Log.warn(
                    "No admin created: set dpp.bootstrap.admin.email and dpp.bootstrap.admin.password " +
                        "(DPP_BOOTSTRAP_ADMIN_EMAIL, DPP_BOOTSTRAP_ADMIN_PASSWORD) to provision the first admin",
                )
            }

            BootstrapOutcome.ALREADY_PROVISIONED -> {
                Unit
            }
        }
    }
}
