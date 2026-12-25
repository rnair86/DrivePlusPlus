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
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.InstructorView
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.model.requireNonNegativeYearsExperience
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Instant
import java.util.UUID

data class RegisterInstructorCommand(
    val email: String,
    val password: String,
    val firstName: String,
    val lastName: String,
    val phone: String?,
    val licenseCertNumber: String?,
    val yearsExperience: Int,
    val specialties: List<String>,
    val vehicleAssigned: String?,
)

data class InstructorRegisteredPayload(
    val instructorId: UUID,
    val email: String,
    val firstName: String,
    val lastName: String,
)

interface RegisterInstructor {
    fun execute(command: RegisterInstructorCommand): InstructorView
}

class RegisterInstructorUseCase(
    private val userAccountRepository: UserAccountRepository,
    private val instructorProfileRepository: InstructorProfileRepository,
    private val passwordHasher: PasswordHasher,
    private val eventPublisher: DomainEventPublisher,
) {
    fun execute(command: RegisterInstructorCommand): InstructorView {
        if (command.password.length > MAX_PASSWORD_LENGTH) throw PasswordTooLongException()
        requireNonNegativeYearsExperience(command.yearsExperience)
        if (userAccountRepository.existsByEmail(command.email)) throw EmailAlreadyRegisteredException(command.email)
        val account =
            userAccountRepository.save(
                UserAccount(
                    UserId(UUID.randomUUID()),
                    command.email,
                    passwordHasher.hash(command.password),
                    UserRole.INSTRUCTOR,
                    AccountStatus.ACTIVE,
                    Instant.now(),
                ),
            )
        val saved =
            instructorProfileRepository.save(
                InstructorProfile(
                    account.id,
                    command.firstName,
                    command.lastName,
                    command.phone,
                    command.licenseCertNumber,
                    command.yearsExperience,
                    command.specialties,
                    command.vehicleAssigned,
                ),
            )
        eventPublisher.publish(
            EventEnvelope(
                eventType = "user.instructor.registered",
                source = "identity-service",
                payload = InstructorRegisteredPayload(account.id.value, account.email, saved.firstName, saved.lastName),
            ),
        )
        return InstructorView(saved, account.email, account.status)
    }
}

class GetInstructorUseCase(
    private val repo: InstructorProfileRepository,
) {
    fun execute(id: UserId): InstructorView = repo.findViewByUserId(id) ?: throw UserNotFoundException(id)
}

class ListInstructorsUseCase(
    private val repo: InstructorProfileRepository,
) {
    fun execute(
        query: String?,
        page: PageRequest,
    ): PageResult<InstructorView> = repo.findAll(query, page)
}

class UpdateInstructorProfileUseCase(
    private val repo: InstructorProfileRepository,
) {
    // Only the requested value is checked, so a bad stored value cannot block an unrelated edit.
    fun execute(
        profile: InstructorProfile,
        requestedYearsExperience: Int? = null,
    ): InstructorProfile {
        requestedYearsExperience?.let(::requireNonNegativeYearsExperience)
        return repo.save(profile)
    }
}
