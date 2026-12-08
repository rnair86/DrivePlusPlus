package org.rnair.driveplusplus.notificationservice.web.api

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.security.identity.SecurityIdentity
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.jwt.build.Jwt
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.everyItem
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationservice.application.usecase.GetNotificationHistoryUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.ListTemplatesUseCase
import org.rnair.driveplusplus.notificationservice.application.usecase.UpdateTemplateUseCase
import org.rnair.driveplusplus.notificationservice.core.models.DeliveryStatus
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationLogRepository
import org.rnair.driveplusplus.notificationservice.core.repository.TemplateRepository
import org.rnair.driveplusplus.notificationservice.web.dtos.TemplateRequest
import java.security.Principal
import java.time.Duration
import java.time.Instant
import java.util.UUID

class NotificationResourceTest {
    @Test
    fun historyForwardsFiltersAndReturnsOk() {
        val history = mockk<GetNotificationHistoryUseCase>()
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000d201")
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        every { history.execute(any(), any(), any(), any()) } returns
            listOf(
                NotificationLogEntry(
                    UUID.randomUUID(),
                    userId,
                    UUID.randomUUID(),
                    NotificationEventType.PAYMENT_DUE,
                    NotificationChannel.EMAIL,
                    DeliveryStatus.SENT,
                    "provider-1",
                    from,
                    null,
                ),
            )

        val response =
            NotificationHistoryResource(history, identity(setOf("ADMIN"), UUID.randomUUID().toString()))
                .history(userId, NotificationEventType.PAYMENT_DUE, from, to)

        assertEquals(200, response.status)
        verify(exactly = 1) { history.execute(userId, NotificationEventType.PAYMENT_DUE, from, to) }
    }

    @Test
    fun nonAdminWithoutUserFilterIsScopedToTheCanonicalSubject() {
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val history = mockk<GetNotificationHistoryUseCase>()
            val caller = UUID.fromString("00000000-0000-0000-0000-00000000d211")
            every { history.execute(any(), any(), any(), any()) } returns emptyList()

            val response =
                NotificationHistoryResource(history, identity(roles, caller.toString()))
                    .history(null, NotificationEventType.PAYMENT_DUE, from, to)

            assertEquals(200, response.status)
            verify(exactly = 1) { history.execute(caller, NotificationEventType.PAYMENT_DUE, from, to) }
        }
    }

    @Test
    fun nonAdminWithOwnUserIdKeepsEventAndDateFilters() {
        val history = mockk<GetNotificationHistoryUseCase>()
        val caller = UUID.fromString("00000000-0000-0000-0000-00000000d212")
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        every { history.execute(any(), any(), any(), any()) } returns emptyList()

        val response =
            NotificationHistoryResource(history, identity(setOf("STUDENT"), caller.toString()))
                .history(caller, NotificationEventType.TEST_REMINDER, from, to)

        assertEquals(200, response.status)
        verify(exactly = 1) { history.execute(caller, NotificationEventType.TEST_REMINDER, from, to) }
    }

    @Test
    fun nonAdminHistoryForAnotherAccountIsRejectedBeforeTheUseCase() {
        val caller = UUID.fromString("00000000-0000-0000-0000-00000000d213")
        val other = UUID.fromString("00000000-0000-0000-0000-00000000d214")
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val history = mockk<GetNotificationHistoryUseCase>()
            every { history.execute(any(), any(), any(), any()) } returns emptyList()

            assertThrows<ForbiddenException> {
                NotificationHistoryResource(history, identity(roles, caller.toString()))
                    .history(other, NotificationEventType.PAYMENT_DUE, from, to)
            }
            verify(exactly = 0) { history.execute(any(), any(), any(), any()) }
        }
    }

    @Test
    fun unverifiedSubjectIsRejectedBeforeHistoryLookup() {
        val target = UUID.fromString("00000000-0000-0000-0000-00000000d215")
        val uppercase = target.toString().uppercase()
        val shortSegment = target.toString().removePrefix("0")
        val nonJwt =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("STUDENT")
                every { principal } returns Principal { target.toString() }
            }
        val callers =
            listOf(
                identity(setOf("STUDENT"), null),
                identity(setOf("STUDENT"), uppercase),
                identity(setOf("STUDENT"), shortSegment),
                identity(setOf("STUDENT"), "not-a-uuid"),
                nonJwt,
            )

        callers.forEach { who ->
            val history = mockk<GetNotificationHistoryUseCase>()
            every { history.execute(any(), any(), any(), any()) } returns emptyList()
            assertThrows<ForbiddenException> {
                NotificationHistoryResource(history, who).history(null, null, null, null)
            }
            assertThrows<ForbiddenException> {
                NotificationHistoryResource(history, who).history(target, null, null, null)
            }
            verify(exactly = 0) { history.execute(any(), any(), any(), any()) }
        }
    }

    @Test
    fun administratorCanQueryHistoryWithOrWithoutAUserFilter() {
        val history = mockk<GetNotificationHistoryUseCase>()
        val recipient = UUID.fromString("00000000-0000-0000-0000-00000000d216")
        val from = Instant.parse("2026-10-01T00:00:00Z")
        val to = Instant.parse("2026-10-31T00:00:00Z")
        every { history.execute(any(), any(), any(), any()) } returns emptyList()
        val resource =
            NotificationHistoryResource(history, identity(setOf("ADMIN"), UUID.randomUUID().toString()))

        assertEquals(200, resource.history(null, NotificationEventType.TEST_REMINDER, from, to).status)
        assertEquals(200, resource.history(recipient, NotificationEventType.TEST_REMINDER, from, to).status)

        verify(exactly = 1) { history.execute(null, NotificationEventType.TEST_REMINDER, from, to) }
        verify(exactly = 1) { history.execute(recipient, NotificationEventType.TEST_REMINDER, from, to) }
    }

    @Test
    fun listsTemplatesAndReturnsOk() {
        val list = mockk<ListTemplatesUseCase>()
        every { list.execute() } returns emptyList()

        val response = TemplateResource(list, mockk(), identity(setOf("ADMIN"), UUID.randomUUID().toString())).list()

        assertEquals(200, response.status)
        verify(exactly = 1) { list.execute() }
    }

    @Test
    fun savesTemplateFieldsAndReturnsOk() {
        val update = mockk<UpdateTemplateUseCase>()
        every { update.execute(any(), any(), any(), any()) } returns
            NotificationTemplate(
                UUID.randomUUID(),
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                "Upcoming test",
                "Hi {{recipient}}",
            )

        val response =
            TemplateResource(mockk(), update, identity(setOf("ADMIN"), UUID.randomUUID().toString())).save(
                TemplateRequest(
                    NotificationEventType.TEST_REMINDER,
                    NotificationChannel.EMAIL,
                    "Upcoming test",
                    "Hi {{recipient}}",
                ),
            )

        assertEquals(200, response.status)
        verify(exactly = 1) {
            update.execute(NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, "Upcoming test", "Hi {{recipient}}")
        }
    }

    @Test
    fun signedInNonAdminCannotListOrUpdateTemplates() {
        val request =
            TemplateRequest(
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                "Should not save",
                "Should not save",
            )
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val list = mockk<ListTemplatesUseCase>()
            val update = mockk<UpdateTemplateUseCase>()
            every { list.execute() } returns emptyList()
            every { update.execute(any(), any(), any(), any()) } returns
                NotificationTemplate(
                    UUID.randomUUID(),
                    request.eventType,
                    request.channel,
                    request.subjectTemplate,
                    request.bodyTemplate,
                )
            val resource = TemplateResource(list, update, identity(roles, UUID.randomUUID().toString()))

            assertThrows<ForbiddenException> { resource.list() }
            assertThrows<ForbiddenException> { resource.save(request) }
            verify(exactly = 0) { list.execute() }
            verify(exactly = 0) { update.execute(any(), any(), any(), any()) }
        }
    }

    private fun identity(
        roles: Set<String>,
        subject: String?,
    ): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk {
            every { this@mockk.roles } returns roles
            every { this@mockk.principal } returns principalJwt
        }
    }
}

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
class NotificationResourceHttpTest {
    @Inject
    lateinit var logRepository: NotificationLogRepository

    @Inject
    lateinit var templateRepository: TemplateRepository

    @Inject
    lateinit var entityManager: EntityManager

    private val userIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        QuarkusTransaction.requiringNew().run {
            userIds.forEach {
                entityManager
                    .createNativeQuery("DELETE FROM notification_log WHERE user_id = ?1")
                    .setParameter(1, it)
                    .executeUpdate()
            }
        }
        userIds.clear()
    }

    @Test
    fun unauthenticatedCallsReturn401() {
        listOf<String?>(null, "not.a.jwt").forEach { bearer ->
            fun request() = given().apply { if (bearer != null) auth().oauth2(bearer) }

            request()
                .`when`()
                .get("/api/v1/notifications")
                .then()
                .statusCode(401)
            request()
                .`when`()
                .get("/api/v1/templates")
                .then()
                .statusCode(401)
            request()
                .contentType(ContentType.JSON)
                .body(templateBody("Should not save", "Should not save"))
                .`when`()
                .put("/api/v1/templates")
                .then()
                .statusCode(401)
        }
    }

    @Test
    fun recipientSeesOnlyOwnHistory() {
        val caller = newUser()
        val other = newUser()
        val ownEvent = UUID.randomUUID()
        val otherEvent = UUID.randomUUID()
        val inRange = Instant.parse("2026-10-20T00:00:00Z")
        val outOfRange = Instant.parse("2026-09-01T00:00:00Z")
        saveLog(caller, ownEvent, NotificationEventType.PAYMENT_DUE, inRange)
        saveLog(caller, UUID.randomUUID(), NotificationEventType.TEST_REMINDER, inRange)
        saveLog(caller, UUID.randomUUID(), NotificationEventType.PAYMENT_DUE, outOfRange)
        saveLog(other, otherEvent, NotificationEventType.PAYMENT_DUE, inRange)
        val token = token(caller.toString(), "STUDENT")

        listOf(null, caller.toString()).forEach { userId ->
            val request =
                given()
                    .auth()
                    .oauth2(token)
                    .queryParam("eventType", "PAYMENT_DUE")
                    .queryParam("from", "2026-10-01T00:00:00Z")
                    .queryParam("to", "2026-10-31T00:00:00Z")
            if (userId != null) request.queryParam("userId", userId)

            request
                .`when`()
                .get("/api/v1/notifications")
                .then()
                .statusCode(200)
                .body("userId", everyItem(equalTo(caller.toString())))
                .body("sourceEventId", hasItem(ownEvent.toString()))
                .body("sourceEventId", not(hasItem(otherEvent.toString())))
        }
    }

    @Test
    fun targetingAnotherAccountOrANonCanonicalSubjectReturns403() {
        val caller = UUID.fromString("00000000-0000-0000-0000-00000000d217")
        userIds += caller
        val other = newUser()
        val otherEvent = UUID.randomUUID()
        saveLog(other, otherEvent, NotificationEventType.PAYMENT_DUE, Instant.parse("2026-10-20T00:00:00Z"))

        given()
            .auth()
            .oauth2(token(caller.toString(), "STUDENT"))
            .queryParam("userId", other.toString())
            .`when`()
            .get("/api/v1/notifications")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(token(caller.toString().uppercase(), "STUDENT"))
            .`when`()
            .get("/api/v1/notifications")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(token(caller.toString().uppercase(), "INSTRUCTOR"))
            .queryParam("userId", caller.toString())
            .`when`()
            .get("/api/v1/notifications")
            .then()
            .statusCode(403)
    }

    @Test
    fun administratorCanQueryAcrossAccountsOrOneRecipient() {
        val first = newUser()
        val second = newUser()
        val firstEvent = UUID.randomUUID()
        val secondEvent = UUID.randomUUID()
        saveLog(first, firstEvent, NotificationEventType.PAYMENT_DUE, Instant.parse("2026-10-20T00:00:00Z"))
        saveLog(second, secondEvent, NotificationEventType.TEST_REMINDER, Instant.parse("2026-10-21T00:00:00Z"))
        val admin = token(UUID.randomUUID().toString(), "ADMIN")

        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/notifications")
            .then()
            .statusCode(200)
            .body("sourceEventId", hasItem(firstEvent.toString()))
            .body("sourceEventId", hasItem(secondEvent.toString()))

        given()
            .auth()
            .oauth2(admin)
            .queryParam("userId", second.toString())
            .queryParam("eventType", "TEST_REMINDER")
            .`when`()
            .get("/api/v1/notifications")
            .then()
            .statusCode(200)
            .body("userId", everyItem(equalTo(second.toString())))
            .body("sourceEventId", hasItem(secondEvent.toString()))
            .body("sourceEventId", not(hasItem(firstEvent.toString())))
    }

    @Test
    fun nonAdminTemplateCallsReturn403AndLeaveTheTemplateUnchanged() {
        val before = storedTemplate()
        val body = templateBody("Should not save", "Should not save")
        listOf("STUDENT", "INSTRUCTOR").forEach { role ->
            val bearer = token(UUID.randomUUID().toString(), role)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/templates")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(body)
                .`when`()
                .put("/api/v1/templates")
                .then()
                .statusCode(403)
        }
        assertEquals(before, storedTemplate())
    }

    @Test
    fun administratorCanListAndUpdateTemplates() {
        val before = storedTemplate()
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        try {
            given()
                .auth()
                .oauth2(admin)
                .`when`()
                .get("/api/v1/templates")
                .then()
                .statusCode(200)

            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body(templateBody("Admin subject", "Admin body"))
                .`when`()
                .put("/api/v1/templates")
                .then()
                .statusCode(200)
                .body("eventType", equalTo("TEST_REMINDER"))
                .body("bodyTemplate", equalTo("Admin body"))

            assertEquals("Admin body", storedTemplate().bodyTemplate)
        } finally {
            QuarkusTransaction.requiringNew().run { templateRepository.save(before) }
        }
    }

    private fun storedTemplate(): NotificationTemplate =
        QuarkusTransaction.requiringNew().call {
            templateRepository.find(NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL)
                ?: error("seeded TEST_REMINDER email template is missing")
        }

    private fun saveLog(
        userId: UUID,
        sourceEventId: UUID,
        eventType: NotificationEventType,
        sentAt: Instant,
    ) {
        QuarkusTransaction.requiringNew().run {
            logRepository.save(
                NotificationLogEntry(
                    UUID.randomUUID(),
                    userId,
                    sourceEventId,
                    eventType,
                    NotificationChannel.EMAIL,
                    DeliveryStatus.SENT,
                    null,
                    sentAt,
                    null,
                ),
            )
        }
    }

    private fun newUser(): UUID = UUID.randomUUID().also { userIds += it }

    private fun templateBody(
        subject: String,
        body: String,
    ) = """{"eventType":"TEST_REMINDER","channel":"EMAIL","subjectTemplate":"$subject","bodyTemplate":"$body"}"""

    private fun token(
        subject: String?,
        role: String,
    ): String {
        val builder = Jwt.issuer("user-service").groups(setOf(role)).expiresIn(Duration.ofMinutes(5))
        if (subject != null) builder.subject(subject)
        return builder.sign()
    }
}
