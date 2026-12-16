package org.rnair.driveplusplus.userservice.application.usecase

import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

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
        if (!USABLE_EMAIL.matches(email)) throw UserNotFoundException(id)
        return email
    }

    private companion object {
        val USABLE_EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
