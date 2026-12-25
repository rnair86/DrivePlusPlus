package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudent
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfile
import org.rnair.driveplusplus.userservice.application.usecase.UpdateStudentProfileUseCase
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

@ApplicationScoped
class RegisterStudentAdapter(
    userAccountRepository: UserAccountRepository,
    studentProfileRepository: StudentProfileRepository,
    passwordHasher: PasswordHasher,
    eventPublisher: DomainEventPublisher,
) : RegisterStudent {
    private val delegate = RegisterStudentUseCase(userAccountRepository, studentProfileRepository, passwordHasher, eventPublisher)

    @Transactional
    override fun execute(command: RegisterStudentCommand) = delegate.execute(command)
}

@ApplicationScoped
class UpdateStudentProfileAdapter(
    studentProfileRepository: StudentProfileRepository,
) : UpdateStudentProfile {
    private val delegate = UpdateStudentProfileUseCase(studentProfileRepository)

    @Transactional
    override fun execute(
        id: UserId,
        change: (StudentProfile) -> StudentProfile,
    ) = delegate.execute(id, change)
}
