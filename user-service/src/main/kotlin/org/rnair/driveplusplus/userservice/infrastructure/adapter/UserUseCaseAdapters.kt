package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUserUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatusUseCase
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class UpdateAccountStatusAdapter(
    userAccountRepository: UserAccountRepository,
    eventPublisher: DomainEventPublisher,
) {
    private val delegate = UpdateAccountStatusUseCase(userAccountRepository, eventPublisher)

    @Transactional
    fun execute(
        id: UserId,
        newStatus: AccountStatus,
    ) = delegate.execute(id, newStatus)
}

@ApplicationScoped
class AuthenticateUserAdapter(
    userAccountRepository: UserAccountRepository,
    passwordHasher: PasswordHasher,
    tokenIssuer: TokenIssuer,
) {
    private val delegate = AuthenticateUserUseCase(userAccountRepository, passwordHasher, tokenIssuer)

    fun execute(
        email: String,
        password: String,
    ): String = delegate.execute(email, password)
}
