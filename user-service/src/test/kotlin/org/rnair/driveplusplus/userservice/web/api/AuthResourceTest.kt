package org.rnair.driveplusplus.userservice.web.api

import com.fasterxml.jackson.databind.ObjectMapper
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.quarkus.elytron.security.common.BcryptUtil
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.restassured.response.Response
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticateUser
import org.rnair.driveplusplus.userservice.application.usecase.AuthenticationResult
import org.rnair.driveplusplus.userservice.application.usecase.LogoutSession
import org.rnair.driveplusplus.userservice.application.usecase.RefreshResult
import org.rnair.driveplusplus.userservice.application.usecase.RefreshSession
import org.rnair.driveplusplus.userservice.core.exceptions.InvalidCredentialsException
import org.rnair.driveplusplus.userservice.core.exceptions.MAX_PASSWORD_LENGTH
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.RefreshTokenCodec
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.web.dtos.LoginRequest
import org.rnair.driveplusplus.userservice.web.dtos.LoginResponse
import java.sql.Timestamp
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class AuthResourceTest {
    @Inject
    lateinit var fixtures: UserServiceTestFixtures

    @Inject
    lateinit var entityManager: EntityManager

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

    private fun refresh(
        cookieValue: String? = null,
        csrf: String? = "1",
    ): Response {
        val spec = given()
        if (csrf != null) {
            spec.header("X-DPP-CSRF", csrf)
        }
        if (cookieValue != null) {
            spec.cookie(AuthResource.REFRESH_COOKIE_NAME, cookieValue)
        }
        return spec.`when`().post("/api/v1/auth/refresh")
    }

    private fun logout(
        cookieValue: String? = null,
        csrf: String? = "1",
    ): Response {
        val spec = given()
        if (csrf != null) {
            spec.header("X-DPP-CSRF", csrf)
        }
        if (cookieValue != null) {
            spec.cookie(AuthResource.REFRESH_COOKIE_NAME, cookieValue)
        }
        return spec.`when`().post("/api/v1/auth/logout")
    }

    private fun updateStatusViaApi(
        adminToken: String,
        targetId: UUID,
        status: AccountStatus,
    ): Response =
        given()
            .auth()
            .oauth2(adminToken)
            .contentType(ContentType.JSON)
            .body("""{"status":"${status.name}"}""")
            .`when`()
            .patch("/api/v1/users/$targetId/status")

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

    private fun refreshCookieHeader(response: Response): String {
        val header = response.headers.getValues("Set-Cookie").firstOrNull { it.startsWith("${AuthResource.REFRESH_COOKIE_NAME}=") }
        assertNotNull(header, "missing ${AuthResource.REFRESH_COOKIE_NAME} Set-Cookie header")
        return header!!
    }

    private fun assertRefreshCookieAttributes(header: String) {
        assertTrue(header.contains("HttpOnly"), "expected HttpOnly in $header")
        assertTrue(header.contains("Secure"), "expected Secure in $header")
        assertTrue(header.contains("SameSite=Strict"), "expected SameSite=Strict in $header")
        assertTrue(header.contains("Path=/api/v1/auth"), "expected Path=/api/v1/auth in $header")
        assertTrue(header.contains("Max-Age="), "expected Max-Age= in $header")
    }

    private fun assertClearedCookie(response: Response) {
        val header = refreshCookieHeader(response)
        assertRefreshCookieAttributes(header)
        assertTrue(header.contains("Max-Age=0"), "expected Max-Age=0 in $header")
    }

    private fun maxAgeSeconds(header: String): Long =
        Regex("Max-Age=(\\d+)")
            .find(header)!!
            .groupValues[1]
            .toLong()

    private fun tokenCountForUser(userId: UUID): Long =
        QuarkusTransaction.requiringNew().call {
            (
                entityManager
                    .createNativeQuery("select count(*) from refresh_tokens where user_id = ?1")
                    .setParameter(1, userId)
                    .singleResult as Number
            ).toLong()
        }

    private fun unrevokedTokenCountForUser(userId: UUID): Long =
        QuarkusTransaction.requiringNew().call {
            (
                entityManager
                    .createNativeQuery("select count(*) from refresh_tokens where user_id = ?1 and revoked_at is null")
                    .setParameter(1, userId)
                    .singleResult as Number
            ).toLong()
        }

    private fun expiresAtForToken(rawToken: String): Instant =
        QuarkusTransaction.requiringNew().call {
            val raw =
                entityManager
                    .createNativeQuery("select expires_at from refresh_tokens where token_hash = ?1")
                    .setParameter(1, RefreshTokenCodec.sha256Hex(rawToken))
                    .singleResult
            when (raw) {
                is Instant -> raw
                is Timestamp -> raw.toInstant()
                else -> error("unexpected timestamp type: ${raw?.javaClass}")
            }
        }

    private fun expireToken(rawToken: String) {
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery("update refresh_tokens set expires_at = ?1 where token_hash = ?2")
                .setParameter(1, Instant.now().minusSeconds(10))
                .setParameter(2, RefreshTokenCodec.sha256Hex(rawToken))
                .executeUpdate()
        }
    }

    @Test
    fun activeAccountLogsInAndReceivesFifteenMinuteTokenAndRefreshCookie() {
        val account = createAccount(AccountStatus.ACTIVE)

        val response = login(account.email, password)

        assertEquals(200, response.statusCode)
        assertEquals("no-store", response.header("Cache-Control"))
        val token = response.jsonPath().getString("token")
        assertEquals(900L, lifetimeSeconds(token))
        assertEquals(200, callProtectedRoute(token))

        val setCookie = refreshCookieHeader(response)
        assertRefreshCookieAttributes(setCookie)
        val maxAge = maxAgeSeconds(setCookie)
        assertTrue(maxAge in 43100..43200, "expected ~12h Max-Age, got $maxAge")
        assertEquals(1L, tokenCountForUser(account.id.value))
    }

    @Test
    fun validCookieRefreshesTokenWithNewCookieAndSameExpiry() {
        val account = createAccount(AccountStatus.ACTIVE)
        val loginResponse = login(account.email, password)
        val firstRefresh = loginResponse.cookie(AuthResource.REFRESH_COOKIE_NAME)
        val originalExpiry = expiresAtForToken(firstRefresh)

        val refreshResponse = refresh(firstRefresh)

        assertEquals(200, refreshResponse.statusCode)
        assertEquals("no-store", refreshResponse.header("Cache-Control"))
        val newAccessToken = refreshResponse.jsonPath().getString("token")
        val secondRefresh = refreshResponse.cookie(AuthResource.REFRESH_COOKIE_NAME)
        assertNotEquals(firstRefresh, secondRefresh)
        assertEquals(200, callProtectedRoute(newAccessToken))
        assertRefreshCookieAttributes(refreshCookieHeader(refreshResponse))
        assertEquals(originalExpiry, expiresAtForToken(secondRefresh))
    }

    @Test
    fun suspendedAndArchivedAccountsAndWrongPasswordCreateNoCookieOrRow() {
        val active = createAccount(AccountStatus.ACTIVE)
        val wrongPassword = login(active.email, "wrong-password")
        assertEquals(422, wrongPassword.statusCode)
        assertNull(wrongPassword.cookie(AuthResource.REFRESH_COOKIE_NAME))
        assertEquals(0L, tokenCountForUser(active.id.value))

        listOf(AccountStatus.SUSPENDED, AccountStatus.ARCHIVED).forEach { status ->
            val account = createAccount(status)

            val response = login(account.email, password)

            assertEquals(wrongPassword.statusCode, response.statusCode, "status $status")
            assertEquals(wrongPassword.body.asString(), response.body.asString(), "status $status")
            assertNull(response.cookie(AuthResource.REFRESH_COOKIE_NAME), "status $status")
            assertEquals(0L, tokenCountForUser(account.id.value), "status $status")
        }
    }

    @Test
    fun missingUnknownAndExpiredRefreshCookiesReturnSame401AndClearCookie() {
        val account = createAccount(AccountStatus.ACTIVE)
        val expiredCookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)
        expireToken(expiredCookie)

        val missing = refresh(cookieValue = null)
        val unknown = refresh(cookieValue = "unknown-refresh-token")
        val expired = refresh(cookieValue = expiredCookie)

        listOf(missing, unknown, expired).forEach { response ->
            assertEquals(401, response.statusCode)
            assertClearedCookie(response)
        }
        assertEquals(missing.body.asString(), unknown.body.asString())
        assertEquals(missing.body.asString(), expired.body.asString())
    }

    @Test
    fun replayingReplacedTokenReturns401AndRevokesWholeFamily() {
        val account = createAccount(AccountStatus.ACTIVE)
        val firstCookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)
        val secondCookie = refresh(firstCookie).cookie(AuthResource.REFRESH_COOKIE_NAME)

        val replay = refresh(firstCookie)
        assertEquals(401, replay.statusCode)
        assertClearedCookie(replay)

        val newestAfterReplay = refresh(secondCookie)
        assertEquals(401, newestAfterReplay.statusCode)
        assertClearedCookie(newestAfterReplay)
    }

    @Test
    fun concurrentRefreshCallsWithSameTokenEndWithWholeFamilyRevoked() {
        val account = createAccount(AccountStatus.ACTIVE)
        val initialCookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)
        val start = CountDownLatch(1)

        val firstFuture =
            CompletableFuture.supplyAsync {
                start.await()
                refresh(initialCookie)
            }
        val secondFuture =
            CompletableFuture.supplyAsync {
                start.await()
                refresh(initialCookie)
            }
        start.countDown()

        val responses = listOf(firstFuture.get(10, TimeUnit.SECONDS), secondFuture.get(10, TimeUnit.SECONDS))
        val successes = responses.filter { it.statusCode == 200 }
        val failures = responses.filter { it.statusCode == 401 }

        assertEquals(1, successes.size, "expected exactly one 200, got ${responses.map { it.statusCode }}")
        assertEquals(1, failures.size, "expected exactly one 401, got ${responses.map { it.statusCode }}")

        val winningCookie = successes.single().cookie(AuthResource.REFRESH_COOKIE_NAME)
        val followUp = refresh(winningCookie)
        assertEquals(401, followUp.statusCode)
        assertClearedCookie(followUp)
    }

    @Test
    fun refreshAndLogoutRequireCsrfHeaderAndLeaveTokensUntouched() {
        val account = createAccount(AccountStatus.ACTIVE)
        val cookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)

        assertEquals(403, refresh(cookie, csrf = null).statusCode)
        assertEquals(403, refresh(cookie, csrf = "0").statusCode)
        assertEquals(403, logout(cookie, csrf = null).statusCode)
        assertEquals(403, logout(cookie, csrf = "invalid").statusCode)

        assertEquals(1L, unrevokedTokenCountForUser(account.id.value))
        assertEquals(200, refresh(cookie).statusCode)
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
    fun suspendedOrArchivedAccountCannotRefreshEvenAfterReactivation() {
        val admin = createAccount(AccountStatus.ACTIVE, UserRole.ADMIN)
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)
        listOf(AccountStatus.SUSPENDED, AccountStatus.ARCHIVED).forEach { targetStatus ->
            val account = createAccount(AccountStatus.ACTIVE, UserRole.STUDENT)
            val loginResp = login(account.email, password)
            val accessToken = loginResp.jsonPath().getString("token")
            val refreshCookie = loginResp.cookie(AuthResource.REFRESH_COOKIE_NAME)
            assertEquals(900L, lifetimeSeconds(accessToken))

            assertEquals(204, updateStatusViaApi(adminToken, account.id.value, targetStatus).statusCode)
            assertEquals(422, login(account.email, password).statusCode)
            assertEquals(401, refresh(refreshCookie).statusCode)

            assertEquals(204, updateStatusViaApi(adminToken, account.id.value, AccountStatus.ACTIVE).statusCode)
            assertEquals(401, refresh(refreshCookie).statusCode)
        }
    }

    @Test
    fun concurrentSuspensionWithLoginOrRefreshLeavesNoUnrevokedTokens() {
        val admin = createAccount(AccountStatus.ACTIVE, UserRole.ADMIN)
        val adminToken = TestJwtTokens.tokenFor(admin.id.value, UserRole.ADMIN)

        repeat(5) {
            val loginTarget = createAccount(AccountStatus.ACTIVE, UserRole.STUDENT)
            val loginStart = CountDownLatch(1)
            val loginCall =
                CompletableFuture.supplyAsync {
                    loginStart.await()
                    login(loginTarget.email, password)
                }
            val suspendLoginCall =
                CompletableFuture.supplyAsync {
                    loginStart.await()
                    updateStatusViaApi(adminToken, loginTarget.id.value, AccountStatus.SUSPENDED)
                }
            loginStart.countDown()
            loginCall.get(10, TimeUnit.SECONDS)
            assertEquals(204, suspendLoginCall.get(10, TimeUnit.SECONDS).statusCode)
            assertEquals(0L, unrevokedTokenCountForUser(loginTarget.id.value))

            val refreshTarget = createAccount(AccountStatus.ACTIVE, UserRole.STUDENT)
            val initialCookie = login(refreshTarget.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)
            val refreshStart = CountDownLatch(1)
            val refreshCall =
                CompletableFuture.supplyAsync {
                    refreshStart.await()
                    refresh(initialCookie)
                }
            val suspendRefreshCall =
                CompletableFuture.supplyAsync {
                    refreshStart.await()
                    updateStatusViaApi(adminToken, refreshTarget.id.value, AccountStatus.SUSPENDED)
                }
            refreshStart.countDown()
            refreshCall.get(10, TimeUnit.SECONDS)
            assertEquals(204, suspendRefreshCall.get(10, TimeUnit.SECONDS).statusCode)
            assertEquals(0L, unrevokedTokenCountForUser(refreshTarget.id.value))
        }
    }

    @Test
    fun logoutRevokesCurrentSignInWithoutAffectingAnotherSignIn() {
        val account = createAccount(AccountStatus.ACTIVE)
        val firstSessionCookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)
        val secondSessionCookie = login(account.email, password).cookie(AuthResource.REFRESH_COOKIE_NAME)

        val logoutResponse = logout(firstSessionCookie)
        assertEquals(204, logoutResponse.statusCode)
        assertClearedCookie(logoutResponse)

        assertEquals(401, refresh(firstSessionCookie).statusCode)
        assertEquals(200, refresh(secondSessionCookie).statusCode)

        val noCookieLogout = logout(cookieValue = null)
        assertEquals(204, noCookieLogout.statusCode)
        assertClearedCookie(noCookieLogout)

        val unknownLogout = logout(cookieValue = "unknown-token")
        assertEquals(204, unknownLogout.statusCode)
        assertClearedCookie(unknownLogout)
    }

    @Test
    fun returnsTokenAndCookieWhenCredentialsAreValid() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        val expiresAt = Instant.now().plusSeconds(3600)

        every { auth.execute("user@example.com", "correct-password") } returns
            AuthenticationResult("jwt-token", "refresh-token", expiresAt)

        val resource = AuthResource(auth, refresh, logout)

        val response = resource.login(LoginRequest("user@example.com", "correct-password"))

        assertEquals(200, response.status)
        assertEquals("jwt-token", (response.entity as LoginResponse).token)
        assertEquals("no-store", response.getHeaderString("Cache-Control"))
        verify(exactly = 1) { auth.execute("user@example.com", "correct-password") }
    }

    @Test
    fun propagatesInvalidCredentialsExceptionWhenUseCaseThrows() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()

        every { auth.execute("user@example.com", "wrong-password") } throws InvalidCredentialsException()

        val resource = AuthResource(auth, refresh, logout)

        assertThrows<InvalidCredentialsException> {
            resource.login(LoginRequest("user@example.com", "wrong-password"))
        }

        verify(exactly = 1) { auth.execute("user@example.com", "wrong-password") }
    }

    @Test
    fun refreshUnitDelegatesToUseCaseWhenCsrfHeaderMatches() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        every { refresh.execute("raw-cookie") } returns
            RefreshResult.Refreshed("new-jwt", "new-cookie", Instant.now().plusSeconds(3600))

        val resource = AuthResource(auth, refresh, logout)
        val response = resource.refresh("raw-cookie", "1")

        assertEquals(200, response.status)
        assertEquals("new-jwt", (response.entity as LoginResponse).token)
        verify(exactly = 1) { refresh.execute("raw-cookie") }
    }

    @Test
    fun rejectsOversizedEmailWithoutInvokingUseCase() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        val resource = AuthResource(auth, refresh, logout)
        val oversizedEmail = "a".repeat(AuthResource.MAX_EMAIL_LENGTH + 1 - "@example.com".length) + "@example.com"

        assertThrows<InvalidCredentialsException> {
            resource.login(LoginRequest(oversizedEmail, "correct-password"))
        }

        verify(exactly = 0) { auth.execute(any(), any()) }
    }

    @Test
    fun rejectsOversizedPasswordWithoutInvokingUseCase() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        val resource = AuthResource(auth, refresh, logout)
        val oversizedPassword = "p".repeat(MAX_PASSWORD_LENGTH + 1)

        assertThrows<InvalidCredentialsException> {
            resource.login(LoginRequest("user@example.com", oversizedPassword))
        }

        verify(exactly = 0) { auth.execute(any(), any()) }
    }

    @Test
    fun acceptsEmailAndPasswordAtMaxLength() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        val expiresAt = Instant.now().plusSeconds(3600)
        val maxEmail = "a".repeat(AuthResource.MAX_EMAIL_LENGTH - "@example.com".length) + "@example.com"
        val maxPassword = "p".repeat(MAX_PASSWORD_LENGTH)

        every { auth.execute(maxEmail, maxPassword) } returns
            AuthenticationResult("jwt-token", "refresh-token", expiresAt)

        val resource = AuthResource(auth, refresh, logout)

        val response = resource.login(LoginRequest(maxEmail, maxPassword))

        assertEquals("jwt-token", (response.entity as LoginResponse).token)
        verify(exactly = 1) { auth.execute(maxEmail, maxPassword) }
    }

    @Test
    fun oversizedLoginInputReturns422WithoutCreatingSession() {
        val account = createAccount(AccountStatus.ACTIVE)
        val oversizedEmail = "a".repeat(AuthResource.MAX_EMAIL_LENGTH + 1 - "@example.com".length) + "@example.com"
        val oversizedPassword = "p".repeat(MAX_PASSWORD_LENGTH + 1)

        assertEquals(422, login(oversizedEmail, password).statusCode)
        assertEquals(422, login(account.email, oversizedPassword).statusCode)
        assertEquals(0L, tokenCountForUser(account.id.value))
    }

    @Test
    fun logoutUnitDelegatesToUseCaseWhenCsrfHeaderAndCookiePresent() {
        val auth = mockk<AuthenticateUser>()
        val refresh = mockk<RefreshSession>()
        val logout = mockk<LogoutSession>()
        every { logout.execute("raw-cookie") } just runs

        val resource = AuthResource(auth, refresh, logout)
        val response = resource.logout("raw-cookie", "1")

        assertEquals(204, response.status)
        verify(exactly = 1) { logout.execute("raw-cookie") }
    }
}
