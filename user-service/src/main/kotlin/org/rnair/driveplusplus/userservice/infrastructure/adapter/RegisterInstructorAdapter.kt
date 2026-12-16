package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructor
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorUseCase
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class RegisterInstructorAdapter(
    userAccountRepository: UserAccountRepository,
    instructorProfileRepository: InstructorProfileRepository,
    passwordHasher: PasswordHasher,
    eventPublisher: DomainEventPublisher,
) : RegisterInstructor {
    private val delegate =
        RegisterInstructorUseCase(userAccountRepository, instructorProfileRepository, passwordHasher, eventPublisher)

    @Transactional
    override fun execute(command: RegisterInstructorCommand) = delegate.execute(command)
}
