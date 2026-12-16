package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.paging.PageRequest
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.GetInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.GetRecipientEmailUseCase
import org.rnair.driveplusplus.userservice.application.usecase.ListInstructorsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateInstructorProfileUseCase
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class RegisterInstructorAdapter(
    userAccountRepository: UserAccountRepository,
    instructorProfileRepository: InstructorProfileRepository,
    passwordHasher: PasswordHasher,
    eventPublisher: DomainEventPublisher,
) {
    private val delegate =
        RegisterInstructorUseCase(userAccountRepository, instructorProfileRepository, passwordHasher, eventPublisher)

    @Transactional
    fun execute(command: RegisterInstructorCommand) = delegate.execute(command)
}

@ApplicationScoped
class GetInstructorAdapter(
    instructorProfileRepository: InstructorProfileRepository,
) {
    private val delegate = GetInstructorUseCase(instructorProfileRepository)

    fun execute(id: UserId) = delegate.execute(id)
}

@ApplicationScoped
class ListInstructorsAdapter(
    instructorProfileRepository: InstructorProfileRepository,
) {
    private val delegate = ListInstructorsUseCase(instructorProfileRepository)

    fun execute(page: PageRequest) = delegate.execute(page)
}

@ApplicationScoped
class UpdateInstructorProfileAdapter(
    instructorProfileRepository: InstructorProfileRepository,
) {
    private val delegate = UpdateInstructorProfileUseCase(instructorProfileRepository)

    fun execute(profile: InstructorProfile) = delegate.execute(profile)
}

@ApplicationScoped
class GetRecipientEmailAdapter(
    userAccountRepository: UserAccountRepository,
) {
    private val delegate = GetRecipientEmailUseCase(userAccountRepository)

    fun execute(id: UserId): String = delegate.execute(id)
}
