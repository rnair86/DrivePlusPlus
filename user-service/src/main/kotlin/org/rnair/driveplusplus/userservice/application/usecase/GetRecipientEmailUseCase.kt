package org.rnair.driveplusplus.userservice.application.usecase

import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class GetRecipientEmailUseCase(
    private val userAccountRepository: UserAccountRepository,
) {
    fun execute(id: UserId): String {
        val email =
            userAccountRepository
                .findById(id)
                ?.email
                ?.trim()
                .orEmpty()
        if (email.isEmpty()) throw UserNotFoundException(id)
        return email
    }
}
