package org.rnair.driveplusplus.userservice.web.api

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import jakarta.inject.Inject
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.core.exceptions.UserNotFoundException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.infrastructure.adapter.UpdateAccountStatusAdapter
import org.rnair.driveplusplus.userservice.web.dtos.UpdateStatusRequest
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class UserResourceTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    private val createdUserIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        fixtures.deleteUsers(createdUserIds)
        createdUserIds.clear()
    }

    @Test
    fun returnsNoContentWhenStatusIsUpdatedSuccessfully() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000003001")
        val useCase = mockk<UpdateAccountStatusAdapter>()

        every { useCase.execute(UserId(userId), AccountStatus.SUSPENDED) } just runs

        val resource = UserResource(useCase)

        val response = resource.updateStatus(userId, UpdateStatusRequest(AccountStatus.SUSPENDED))

        assertEquals(204, response.status)
        verify(exactly = 1) { useCase.execute(UserId(userId), AccountStatus.SUSPENDED) }
    }

    @Test
    fun forwardsUserIdAndStatusFromRequestToUseCase() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000003002")
        val useCase = mockk<UpdateAccountStatusAdapter>()

        every { useCase.execute(UserId(userId), AccountStatus.ARCHIVED) } just runs

        val resource = UserResource(useCase)

        resource.updateStatus(userId, UpdateStatusRequest(AccountStatus.ARCHIVED))

        verify(exactly = 1) { useCase.execute(UserId(userId), AccountStatus.ARCHIVED) }
    }

    @Test
    fun updatesToActiveStatus() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000003003")
        val useCase = mockk<UpdateAccountStatusAdapter>()

        every { useCase.execute(UserId(userId), AccountStatus.ACTIVE) } just runs

        val resource = UserResource(useCase)

        val response = resource.updateStatus(userId, UpdateStatusRequest(AccountStatus.ACTIVE))

        assertEquals(204, response.status)
        verify(exactly = 1) { useCase.execute(UserId(userId), AccountStatus.ACTIVE) }
    }

    @Test
    fun propagatesUserNotFoundExceptionWhenUseCaseThrows() {
        val userId = UUID.fromString("00000000-0000-0000-0000-000000003004")
        val useCase = mockk<UpdateAccountStatusAdapter>()

        every { useCase.execute(UserId(userId), AccountStatus.SUSPENDED) } throws UserNotFoundException(UserId(userId))

        val resource = UserResource(useCase)

        assertThrows<UserNotFoundException> {
            resource.updateStatus(userId, UpdateStatusRequest(AccountStatus.SUSPENDED))
        }

        verify(exactly = 1) { useCase.execute(UserId(userId), AccountStatus.SUSPENDED) }
    }

    @Test
    fun unauthenticatedStatusUpdateReturns401AndLeavesStatusUnchanged() {
        val target = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${target.id.value}/status")
            .then()
            .statusCode(401)

        assertEquals(AccountStatus.ACTIVE, fixtures.findAccount(target.id.value)?.status)
    }

    @Test
    fun adminCanUpdateAccountStatusAndPersistChange() {
        val admin = fixtures.createUser(UserRole.ADMIN).also { createdUserIds += it.id.value }
        val target = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN))
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${target.id.value}/status")
            .then()
            .statusCode(204)

        assertEquals(AccountStatus.SUSPENDED, fixtures.findAccount(target.id.value)?.status)
    }

    @Test
    fun studentCannotUpdateAnotherUsersStatusAndLeavesStatusUnchanged() {
        val student = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }
        val target = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(student.id.value, UserRole.STUDENT))
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${target.id.value}/status")
            .then()
            .statusCode(403)

        assertEquals(AccountStatus.ACTIVE, fixtures.findAccount(target.id.value)?.status)
    }

    @Test
    fun studentCannotUpdateOwnStatusAndLeavesStatusUnchanged() {
        val student = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(student.id.value, UserRole.STUDENT))
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${student.id.value}/status")
            .then()
            .statusCode(403)

        assertEquals(AccountStatus.ACTIVE, fixtures.findAccount(student.id.value)?.status)
    }

    @Test
    fun instructorCannotUpdateAnotherUsersStatusAndLeavesStatusUnchanged() {
        val instructor = fixtures.createUser(UserRole.INSTRUCTOR).also { createdUserIds += it.id.value }
        val target = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(instructor.id.value, UserRole.INSTRUCTOR))
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${target.id.value}/status")
            .then()
            .statusCode(403)

        assertEquals(AccountStatus.ACTIVE, fixtures.findAccount(target.id.value)?.status)
    }

    @Test
    fun instructorCannotUpdateOwnStatusAndLeavesStatusUnchanged() {
        val instructor = fixtures.createUser(UserRole.INSTRUCTOR).also { createdUserIds += it.id.value }

        given()
            .auth()
            .oauth2(TestJwtTokens.tokenFor(instructor.id.value, UserRole.INSTRUCTOR))
            .contentType(ContentType.JSON)
            .body("""{"status":"SUSPENDED"}""")
            .`when`()
            .patch("/api/v1/users/${instructor.id.value}/status")
            .then()
            .statusCode(403)

        assertEquals(AccountStatus.ACTIVE, fixtures.findAccount(instructor.id.value)?.status)
    }

    @Test
    fun notificationServiceReceivesOnlyTheCurrentEmail() {
        val account = fixtures.createUser(UserRole.STUDENT).also { createdUserIds += it.id.value }

        given()
            .auth()
            .preemptive()
            .basic("notification-service", "local-notification-credential")
            .`when`()
            .get("/internal/recipients/${account.id.value}/email")
            .then()
            .statusCode(200)
            .body("email", equalTo(account.email))
            .body("size()", equalTo(1))
    }

    @Test
    fun anonymousAndUserTokensCannotReadRecipientEmail() {
        val account = fixtures.createUser(UserRole.INSTRUCTOR).also { createdUserIds += it.id.value }
        val path = "/internal/recipients/${account.id.value}/email"

        given()
            .`when`()
            .get(path)
            .then()
            .statusCode(401)
        listOf(UserRole.ADMIN, UserRole.STUDENT, UserRole.INSTRUCTOR).forEach { role ->
            given()
                .auth()
                .oauth2(TestJwtTokens.tokenFor(account.id.value, role))
                .`when`()
                .get(path)
                .then()
                .statusCode(403)
        }
        given()
            .auth()
            .preemptive()
            .basic("notification-service", "wrong-credential")
            .`when`()
            .get(path)
            .then()
            .statusCode(401)
    }

    @Test
    fun malformedUuidIsAClientErrorAndUnknownOrBlankAddressIs404() {
        given()
            .auth()
            .preemptive()
            .basic("notification-service", "local-notification-credential")
            .`when`()
            .get("/internal/recipients/not-a-uuid/email")
            .then()
            .statusCode(400)
        given()
            .auth()
            .preemptive()
            .basic("notification-service", "local-notification-credential")
            .`when`()
            .get("/internal/recipients/0-0-0-0-1/email")
            .then()
            .statusCode(400)

        given()
            .auth()
            .preemptive()
            .basic("notification-service", "local-notification-credential")
            .`when`()
            .get("/internal/recipients/${UUID.randomUUID()}/email")
            .then()
            .statusCode(404)

        val blank = fixtures.createUser(UserRole.STUDENT, email = " ").also { createdUserIds += it.id.value }
        val unusable = fixtures.createUser(UserRole.STUDENT, email = "invalid-address").also { createdUserIds += it.id.value }
        listOf(blank, unusable).forEach { account ->
            given()
                .auth()
                .preemptive()
                .basic("notification-service", "local-notification-credential")
                .`when`()
                .get("/internal/recipients/${account.id.value}/email")
                .then()
                .statusCode(404)
        }
    }
}
