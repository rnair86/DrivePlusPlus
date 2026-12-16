package org.rnair.driveplusplus.userservice.web.api

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.elytron.security.common.BcryptUtil
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.Response
import jakarta.inject.Inject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.infrastructure.adapter.AuthenticateUserAdapter
import org.rnair.driveplusplus.userservice.web.dtos.LoginRequest
import java.util.Base64
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class AuthResourceTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    private val createdUserIds = mutableListOf<UUID>()
    private val password = "correct-password"

    @AfterEach
    fun cleanup() {
        fixtures.deleteUsers(createdUserIds)
        createdUserIds.clear()
    }

    private fun createAccount(
        status: AccountStatus,
        role: UserRole = UserRole.ADMIN,
    ): UserAccount =
        fixtures.createUser(role, status, passwordHash = BcryptUtil.bcryptHash(password)).also { createdUserIds += it.id.value }

    private fun login(
        email: String,
        password: String,
    ): Response =
        given()
            .contentType(ContentType.JSON)
            .body("""{"email":"$email","password":"$password"}""")
            .`when`()
            .post("/api/v1/auth/login")

    // Admin-only list route, so a 200 proves the token was accepted and a 401 proves it was rejected
    private fun callProtectedRoute(token: String): Int =
        given()
            .auth()
            .oauth2(token)
            .`when`()
            .get("/api/v1/students")
            .statusCode()

    private fun lifetimeSeconds(token: String): Long {
        val claims = ObjectMapper().readTree(Base64.getUrlDecoder().decode(token.split(".")[1]))
        return claims["exp"].asLong() - claims["iat"].asLong()
    }

    @Test
    fun activeAccountLogsInAndReceivesFifteenMinuteTokenAcceptedByProtectedRoute() {
        val account = createAccount(AccountStatus.ACTIVE)

        val response = login(account.email, password)

        assertEquals(200, response.statusCode)
        val token = response.jsonPath().getString("token")
        assertEquals(900L, lifetimeSeconds(token))
        assertEquals(200, callProtectedRoute(token))
    }

    @Test
    fun suspendedAndArchivedAccountsGetTheSameFailureAsAWrongPassword() {
        val active = createAccount(AccountStatus.ACTIVE)
        val wrongPassword = login(active.email, "wrong-password")
        assertEquals(422, wrongPassword.statusCode)

        listOf(AccountStatus.SUSPENDED, AccountStatus.ARCHIVED).forEach { status ->
            val account = createAccount(status)

            val response = login(account.email, password)

            assertEquals(wrongPassword.statusCode, response.statusCode, "status $status")
            assertEquals(wrongPassword.body.asString(), response.body.asString(), "status $status")
        }
    }

    @Test
    fun tokenThatExpiredFiveSecondsAgoIsRejectedByProtectedRoute() {
        val adminId = UUID.randomUUID()

        assertEquals(200, callProtectedRoute(TestJwtTokens.tokenFor(adminId, UserRole.ADMIN)))
        assertEquals(
            401,
            callProtectedRoute(TestJwtTokens.tokenExpiredSecondsAgo(adminId, UserRole.ADMIN, secondsAgo = 5)),
        )
    }

    @Test
    fun accountSuspendedAfterLoginCannotLogInAgainAndItsTokenIsBoundedToFifteenMinutes() {
        val account = createAccount(AccountStatus.ACTIVE)
        val token = login(account.email, password).jsonPath().getString("token")

        fixtures.setStatus(account.id.value, AccountStatus.SUSPENDED)

        assertEquals(422, login(account.email, password).statusCode)
        assertEquals(900L, lifetimeSeconds(token))
    }

    @Test
    fun returnsTokenWrappedInLoginResponseWhenCredentialsAreValid() {
        val useCase = mockk<AuthenticateUserAdapter>()

        every { useCase.execute("user@example.com", "correct-password") } returns "jwt-token"

        val resource = AuthResource(useCase)

        val response = resource.login(LoginRequest("user@example.com", "correct-password"))

        assertEquals("jwt-token", response.token)
        verify(exactly = 1) { useCase.execute("user@example.com", "correct-password") }
    }

    @Test
    fun forwardsEmailAndPasswordFromRequestToUseCase() {
        val useCase = mockk<AuthenticateUserAdapter>()

        every { useCase.execute("admin@example.com", "secret") } returns "admin-jwt"

        val resource = AuthResource(useCase)

        val response = resource.login(LoginRequest("admin@example.com", "secret"))

        assertEquals("admin-jwt", response.token)
        verify(exactly = 1) { useCase.execute("admin@example.com", "secret") }
    }

    @Test
    fun propagatesInvalidCredentialsExceptionWhenUseCaseThrows() {
        val useCase = mockk<AuthenticateUserAdapter>()

        every { useCase.execute("user@example.com", "wrong-password") } throws InvalidCredentialsException()

        val resource = AuthResource(useCase)

        assertThrows<InvalidCredentialsException> {
            resource.login(LoginRequest("user@example.com", "wrong-password"))
        }

        verify(exactly = 1) { useCase.execute("user@example.com", "wrong-password") }
    }
}
