package org.rnair.driveplusplus.userservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
import org.rnair.driveplusplus.userservice.core.exceptions.EmailAlreadyRegisteredException
import org.rnair.driveplusplus.userservice.core.exceptions.MAX_PASSWORD_LENGTH
import org.rnair.driveplusplus.userservice.core.exceptions.PasswordTooLongException
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.StudentView
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class RegisterStudentCommand(
    val email: String,
    val password: String,
    val firstName: String,
    val lastName: String,
    val phone: String?,
    val dateOfBirth: LocalDate?,
    val guardianContact: String?,
)

data class StudentRegisteredPayload(
    val studentId: UUID,
    val email: String,
    val firstName: String,
    val lastName: String,
)

interface RegisterStudent {
    fun execute(command: RegisterStudentCommand): StudentView
}

class RegisterStudentUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val studentProfileRepository: StudentProfileRepository,
    private val passwordHasher: PasswordHasher,
    private val eventPublisher: DomainEventPublisher,
) {
    fun execute(command: RegisterStudentCommand): StudentView {
        if (command.password.length > MAX_PASSWORD_LENGTH) throw PasswordTooLongException()
        if (userAccountRepository.existsByEmail(command.email)) throw EmailAlreadyRegisteredException(command.email)

        val account =
            userAccountRepository.save(
                UserAccount(
                    UserId(UUID.randomUUID()),
                    command.email,
                    passwordHasher.hash(command.password),
                    UserRole.STUDENT,
                    AccountStatus.ACTIVE,
                    Instant.now(),
                ),
            )
        val profile =
            StudentProfile(
                account.id,
                command.firstName,
                command.lastName,
                command.phone,
                command.dateOfBirth,
                command.guardianContact,
            )
        profile.requireGuardianContactWhenMinor()

        val saved = studentProfileRepository.save(profile)
        eventPublisher.publish(
            EventEnvelope(
                eventType = "user.student.registered",
                source = "identity-service",
                payload = StudentRegisteredPayload(account.id.value, account.email, saved.firstName, saved.lastName),
            ),
        )
        return StudentView(saved, account.email, account.status)
    }
}

class GetStudentUseCase(
    private val repo: StudentProfileRepository,
) {
    fun execute(id: UserId): StudentView = repo.findViewByUserId(id) ?: throw UserNotFoundException(id)
}

class SearchStudentsUseCase(
    private val repo: StudentProfileRepository,
) {
    fun execute(
        query: String?,
        page: PageRequest,
    ): PageResult<StudentView> = repo.search(query, page)
}

interface UpdateStudentProfile {
    /** Applies [change] to the stored profile. Concurrent updates of one student run one after another. */
    fun execute(
        id: UserId,
        change: (StudentProfile) -> StudentProfile,
    ): StudentView
}

class UpdateStudentProfileUseCase(
    private val repo: StudentProfileRepository,
) {
    fun execute(
        id: UserId,
        change: (StudentProfile) -> StudentProfile,
    ): StudentView {
        val current = repo.findViewByUserIdForUpdate(id) ?: throw UserNotFoundException(id)
        val profile = change(current.profile)
        profile.requireGuardianContactWhenMinor()
        return current.copy(profile = repo.save(profile))
    }
}
