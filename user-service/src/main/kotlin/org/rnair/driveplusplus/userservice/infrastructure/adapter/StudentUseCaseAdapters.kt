package org.rnair.driveplusplus.userservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.paging.PageRequest
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.application.usecase.GetStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.SearchStudentsUseCase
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
) {
    private val delegate = RegisterStudentUseCase(userAccountRepository, studentProfileRepository, passwordHasher, eventPublisher)

    @Transactional
    fun execute(command: RegisterStudentCommand) = delegate.execute(command)
}

@ApplicationScoped
class GetStudentAdapter(
    studentProfileRepository: StudentProfileRepository,
) {
    private val delegate = GetStudentUseCase(studentProfileRepository)

    fun execute(id: UserId) = delegate.execute(id)
}

@ApplicationScoped
class SearchStudentsAdapter(
    studentProfileRepository: StudentProfileRepository,
) {
    private val delegate = SearchStudentsUseCase(studentProfileRepository)

    fun execute(
        query: String?,
        page: PageRequest,
    ) = delegate.execute(query, page)
}

@ApplicationScoped
class UpdateStudentProfileAdapter(
    studentProfileRepository: StudentProfileRepository,
) {
    private val delegate = UpdateStudentProfileUseCase(studentProfileRepository)

    @Transactional
    fun execute(profile: StudentProfile) = delegate.execute(profile)
}
