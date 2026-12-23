package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.core.JsonProcessingException
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.transaction.Status
import jakarta.transaction.TransactionRequiredException
import jakarta.transaction.TransactionSynchronizationRegistry
import jakarta.transaction.TransactionalException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructor
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudent
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatus
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import org.rnair.driveplusplus.userservice.web.api.UserServiceTestFixtures
import java.time.LocalDate
import java.util.UUID

private class ForcedRollback : RuntimeException("forced rollback")

private class UnserializablePayload {
    val self: UnserializablePayload get() = this
}

@QuarkusTest
class UserOutboxAtomicityTest {
    @Inject lateinit var registerStudent: RegisterStudent

    @Inject lateinit var registerInstructor: RegisterInstructor

    @Inject lateinit var updateStatus: UpdateAccountStatus

    @Inject lateinit var accounts: UserAccountRepository

    @Inject lateinit var fixtures: UserServiceTestFixtures

    @Inject lateinit var support: OutboxTestSupport

    @Inject lateinit var publisher: DomainEventPublisher

    @Inject lateinit var transactions: TransactionSynchronizationRegistry

    private val createdEventIds = mutableListOf<UUID>()
    private val createdUserIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanUp() {
        support.deleteOutbox(createdEventIds)
        support.deleteUsers(createdUserIds)
    }

    private fun studentCommand(email: String) =
        RegisterStudentCommand(email, "pw", "Sam", "Student", "555-0100", LocalDate.of(1999, 1, 1), null)

    private fun instructorCommand(email: String) =
        RegisterInstructorCommand(email, "pw", "Ida", "Instructor", "555-0200", "CERT-1", 4, listOf("city"), "CAR-1")

    @Test
    fun studentRegistrationCommitsAccountAndOutboxRowTogether() {
        val email = "outbox-student-${UUID.randomUUID()}@example.com"

        val profile = registerStudent.execute(studentCommand(email))

        createdUserIds += profile.profile.userId.value
        val id =
            profile.profile.userId.value
                .toString()
        createdEventIds += support.eventIdsByPayload("studentId", id)
        assertEquals(1, support.accountCount(email))
        assertEquals(1, support.outboxCount("user.student.registered", "studentId", id))
    }

    @Test
    fun studentRegistrationRollbackPersistsNeitherAccountNorOutboxRow() {
        val email = "outbox-student-${UUID.randomUUID()}@example.com"

        assertThrows<ForcedRollback> {
            QuarkusTransaction.requiringNew().run {
                registerStudent.execute(studentCommand(email))
                throw ForcedRollback()
            }
        }

        assertEquals(0, support.accountCount(email))
        assertEquals(0, support.count("select count(*) from outbox_events where payload ->> 'email' = ?1", email))
    }

    @Test
    fun instructorRegistrationCommitsAccountAndOutboxRowTogether() {
        val email = "outbox-instructor-${UUID.randomUUID()}@example.com"

        val profile = registerInstructor.execute(instructorCommand(email))

        createdUserIds += profile.profile.userId.value
        val id =
            profile.profile.userId.value
                .toString()
        createdEventIds += support.eventIdsByPayload("instructorId", id)
        assertEquals(1, support.accountCount(email))
        assertEquals(1, support.outboxCount("user.instructor.registered", "instructorId", id))
    }

    @Test
    fun instructorRegistrationRollbackPersistsNeitherAccountNorOutboxRow() {
        val email = "outbox-instructor-${UUID.randomUUID()}@example.com"

        assertThrows<ForcedRollback> {
            QuarkusTransaction.requiringNew().run {
                registerInstructor.execute(instructorCommand(email))
                throw ForcedRollback()
            }
        }

        assertEquals(0, support.accountCount(email))
        assertEquals(0, support.count("select count(*) from outbox_events where payload ->> 'email' = ?1", email))
    }

    @Test
    fun statusChangeCommitsNewStatusAndOutboxRowTogether() {
        val user = fixtures.createUser(UserRole.STUDENT)
        createdUserIds += user.id.value

        updateStatus.execute(user.id, AccountStatus.SUSPENDED)

        val id = user.id.value.toString()
        createdEventIds += support.eventIdsByPayload("userId", id)
        assertEquals(AccountStatus.SUSPENDED, currentStatus(user.id))
        assertEquals(1, support.outboxCount("user.status.changed", "userId", id))
        val payload = support.row(createdEventIds.single())[3] as String
        assertTrue(payload.contains("\"oldStatus\": \"ACTIVE\"") && payload.contains("\"newStatus\": \"SUSPENDED\""), "status payload")
    }

    @Test
    fun statusChangeRollbackKeepsOldStatusAndWritesNoOutboxRow() {
        val user = fixtures.createUser(UserRole.STUDENT)
        createdUserIds += user.id.value

        assertThrows<ForcedRollback> {
            QuarkusTransaction.requiringNew().run {
                updateStatus.execute(user.id, AccountStatus.ARCHIVED)
                throw ForcedRollback()
            }
        }

        assertEquals(AccountStatus.ACTIVE, currentStatus(user.id))
        assertEquals(0, support.outboxCount("user.status.changed", "userId", user.id.value.toString()))
    }

    @Test
    fun recordingOutsideATransactionIsRejected() {
        val e =
            assertThrows<TransactionalException> {
                publisher.publish(
                    EventEnvelope(eventType = "user.status.changed", source = "identity-service", payload = mapOf("k" to "v")),
                )
            }
        assertTrue(e.cause is TransactionRequiredException)
    }

    @Test
    @TestTransaction
    fun serializationFailureMarksTheCallerTransactionForRollback() {
        val event = EventEnvelope(eventType = "user.status.changed", source = "identity-service", payload = UnserializablePayload())

        val failure = assertThrows<Exception> { publisher.publish(event) }

        assertTrue(generateSequence<Throwable>(failure) { it.cause }.any { it is JsonProcessingException })
        assertEquals(Status.STATUS_MARKED_ROLLBACK, transactions.transactionStatus)
    }

    private fun currentStatus(id: UserId): AccountStatus = QuarkusTransaction.requiringNew().call { accounts.findById(id)!!.status }
}
