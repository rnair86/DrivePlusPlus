package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatus
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatusUseCase
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.RefreshTokenRepository
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class UpdateAccountStatusAdapter(
    userAccountRepository: UserAccountRepository,
    eventPublisher: DomainEventPublisher,
    refreshTokenRepository: RefreshTokenRepository,
) : UpdateAccountStatus {
    private val delegate = UpdateAccountStatusUseCase(userAccountRepository, eventPublisher, refreshTokenRepository)

    @Transactional
    override fun execute(
        id: UserId,
        newStatus: AccountStatus,
    ) = delegate.execute(id, newStatus)
}
