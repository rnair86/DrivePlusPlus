package org.rnair.driveplusplus.userservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUserUseCase
import org.rnair.driveplusplus.userservice.application.usecase.GetInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.GetRecipientEmailUseCase
import org.rnair.driveplusplus.userservice.application.usecase.GetStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.ListInstructorsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.SearchStudentsUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UpdateInstructorProfileUseCase
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.TokenIssuer
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository

/** CDI wiring for the non-transactional plain use cases; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun authenticateUserUseCase(
        userAccountRepository: UserAccountRepository,
        passwordHasher: PasswordHasher,
        tokenIssuer: TokenIssuer,
    ) = AuthenticateUserUseCase(userAccountRepository, passwordHasher, tokenIssuer)

    @Produces
    fun getStudentUseCase(studentProfileRepository: StudentProfileRepository) = GetStudentUseCase(studentProfileRepository)

    @Produces
    fun searchStudentsUseCase(studentProfileRepository: StudentProfileRepository) = SearchStudentsUseCase(studentProfileRepository)

    @Produces
    fun getInstructorUseCase(instructorProfileRepository: InstructorProfileRepository) = GetInstructorUseCase(instructorProfileRepository)

    @Produces
    fun listInstructorsUseCase(instructorProfileRepository: InstructorProfileRepository) =
        ListInstructorsUseCase(instructorProfileRepository)

    @Produces
    fun updateInstructorProfileUseCase(instructorProfileRepository: InstructorProfileRepository) =
        UpdateInstructorProfileUseCase(instructorProfileRepository)

    @Produces
    fun getRecipientEmailUseCase(userAccountRepository: UserAccountRepository) = GetRecipientEmailUseCase(userAccountRepository)
}
