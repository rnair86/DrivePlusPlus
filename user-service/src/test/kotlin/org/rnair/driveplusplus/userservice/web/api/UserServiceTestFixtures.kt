package org.rnair.driveplusplus.userservice.web.api

import io.smallrye.jwt.build.Jwt
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.EntityManager
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.InstructorProfile
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import org.rnair.driveplusplus.userservice.core.model.StudentProfile
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.InstructorProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.StudentProfileRepository
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

object TestJwtTokens {
    fun tokenFor(
        userId: UUID,
        role: UserRole,
    ): String = tokenWithRawSubject(userId.toString(), setOf(role.name))

    fun tokenWithRawSubject(
        subject: String?,
        roles: Set<String>,
    ): String {
        val builder = Jwt.issuer("user-service").groups(roles).expiresIn(Duration.ofMinutes(5))
        if (subject != null) {
            builder.subject(subject)
        }
        return builder.sign()
    }

    /** A validly signed token whose exp passed [secondsAgo] seconds ago and that lived 15 minutes. */
    fun tokenExpiredSecondsAgo(
        userId: UUID,
        role: UserRole,
        secondsAgo: Long,
    ): String {
        val expiresAt = Instant.now().minusSeconds(secondsAgo)
        return Jwt
            .issuer("user-service")
            .subject(userId.toString())
            .groups(setOf(role.name))
            .issuedAt(expiresAt.minus(Duration.ofMinutes(15)))
            .expiresAt(expiresAt)
            .sign()
    }
}

@ApplicationScoped
class UserServiceTestFixtures(
    private val entityManager: EntityManager,
    private val userAccountRepository: UserAccountRepository,
    private val studentProfileRepository: StudentProfileRepository,
    private val instructorProfileRepository: InstructorProfileRepository,
) {
    @Transactional
    fun createUser(
        role: UserRole,
        status: AccountStatus = AccountStatus.ACTIVE,
        passwordHash: String = "stored-hash",
        email: String? = null,
        id: UUID = UUID.randomUUID(),
    ): UserAccount =
        userAccountRepository.save(
            UserAccount(
                id = UserId(id),
                email = email ?: "test-$id@example.com",
                passwordHash = passwordHash,
                role = role,
                status = status,
                createdAt = Instant.now(),
            ),
        )

    @Transactional
    fun countInstructors(): Long {
        entityManager.clear()
        return (entityManager.createNativeQuery("select count(*) from instructor_profiles").singleResult as Number).toLong()
    }

    @Transactional
    fun setStatus(
        id: UUID,
        status: AccountStatus,
    ) {
        userAccountRepository.updateStatus(UserId(id), status)
    }

    @Transactional
    fun createStudent(
        firstName: String = "Alex",
        lastName: String = "Rivera",
        phone: String? = "555-1000",
        dateOfBirth: LocalDate? = LocalDate.of(2000, 5, 10),
        guardianContact: String? = null,
        licenseStage: LicenseStage = LicenseStage.LEARNER,
        id: UUID = UUID.randomUUID(),
    ): Pair<UserAccount, StudentProfile> {
        val account = createUser(UserRole.STUDENT, id = id)
        val profile =
            studentProfileRepository.save(
                StudentProfile(
                    userId = account.id,
                    firstName = firstName,
                    lastName = lastName,
                    phone = phone,
                    dateOfBirth = dateOfBirth,
                    guardianContact = guardianContact,
                    licenseStage = licenseStage,
                ),
            )
        return account to profile
    }

    /** A student profile on an existing account of any role. */
    @Transactional
    fun createStudentProfile(
        userId: UserId,
        firstName: String,
        lastName: String,
    ) {
        studentProfileRepository.save(StudentProfile(userId, firstName, lastName, null, null, null))
    }

    @Transactional
    fun createInstructor(
        firstName: String = "Jordan",
        lastName: String = "Lee",
        phone: String? = "555-2000",
        licenseCertNumber: String? = "CERT-1000",
        yearsExperience: Int = 5,
        specialties: List<String> = listOf("city driving"),
        vehicleAssigned: String? = "CAR-100",
    ): Pair<UserAccount, InstructorProfile> {
        val account = createUser(UserRole.INSTRUCTOR)
        val profile =
            instructorProfileRepository.save(
                InstructorProfile(
                    userId = account.id,
                    firstName = firstName,
                    lastName = lastName,
                    phone = phone,
                    licenseCertNumber = licenseCertNumber,
                    yearsExperience = yearsExperience,
                    specialties = specialties,
                    vehicleAssigned = vehicleAssigned,
                ),
            )
        return account to profile
    }

    @Transactional
    fun findAccount(id: UUID): UserAccount? {
        entityManager.clear()
        return userAccountRepository.findById(UserId(id))
    }

    @Transactional
    fun findStudent(id: UUID): StudentProfile? {
        entityManager.clear()
        return studentProfileRepository.findByUserId(UserId(id))
    }

    @Transactional
    fun findInstructor(id: UUID): InstructorProfile? {
        entityManager.clear()
        return instructorProfileRepository.findByUserId(UserId(id))
    }

    @Transactional
    fun accountExistsByEmail(email: String): Boolean {
        entityManager.clear()
        return userAccountRepository.existsByEmail(email)
    }

    @Transactional
    fun deleteUsers(
        ids: Collection<UUID>,
        emails: Collection<String> = emptyList(),
    ) {
        val allIds = ids.toMutableSet()
        if (emails.isNotEmpty()) {
            allIds +=
                entityManager
                    .createQuery("select u.id from UserAccountJpaEntity u where u.email in :emails", UUID::class.java)
                    .setParameter("emails", emails.toList())
                    .resultList
        }
        if (allIds.isEmpty()) return
        val idList = allIds.toList()
        entityManager
            .createNativeQuery("delete from instructor_specialties where user_id in (:ids)")
            .setParameter("ids", idList)
            .executeUpdate()
        entityManager
            .createNativeQuery("delete from instructor_profiles where user_id in (:ids)")
            .setParameter("ids", idList)
            .executeUpdate()
        entityManager
            .createNativeQuery("delete from student_profiles where user_id in (:ids)")
            .setParameter("ids", idList)
            .executeUpdate()
        entityManager
            .createNativeQuery("delete from refresh_tokens where user_id in (:ids)")
            .setParameter("ids", idList)
            .executeUpdate()
        entityManager
            .createNativeQuery("delete from user_accounts where id in (:ids)")
            .setParameter("ids", idList)
            .executeUpdate()
    }
}
