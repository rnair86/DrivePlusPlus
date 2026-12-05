package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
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
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.GetPreferenceMatrixUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.TogglePreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferencesRequest
import java.security.Principal
import java.time.Duration
import java.time.LocalTime
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class PreferenceResourceTest {
    @Inject
    lateinit var repository: NotificationPreferenceRepository

    @Inject
    lateinit var entityManager: EntityManager

    private val userIds = mutableListOf<UUID>()
    private lateinit var probe: PreferenceEventProbe

    @BeforeEach
    fun openProbe() {
        probe = PreferenceEventProbe()
    }

    @AfterEach
    fun cleanup() {
        probe.close()
        QuarkusTransaction.requiringNew().run {
            userIds.forEach {
                entityManager
                    .createNativeQuery("DELETE FROM notification_preferences WHERE user_id = ?1")
                    .setParameter(1, it)
                    .executeUpdate()
            }
        }
        userIds.clear()
    }

    @Test
    fun listsPreferencesForThePathUser() {
        val list = mockk<GetPreferenceMatrixUseCase>()
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000c201")
        every { list.execute(userId) } returns
            listOf(
                NotificationPreference(
                    userId,
                    NotificationEventType.APPOINTMENT_CREATED,
                    NotificationChannel.EMAIL,
                    quietHoursStart = LocalTime.of(22, 0),
                ),
            )

        val result = resource(userId, get = list).list(userId)

        assertEquals(userId, result.single().userId)
        assertEquals("APPOINTMENT_CREATED", result.single().eventType)
        assertEquals("EMAIL", result.single().channel)
        assertEquals(LocalTime.of(22, 0), result.single().quietHoursStart)
    }

    @Test
    fun upsertUsesThePathUserIdAndReturnsOk() {
        val upsert = mockk<UpsertPreferencesUseCase>()
        val pathUserId = UUID.fromString("00000000-0000-0000-0000-00000000c202")
        val start = LocalTime.of(21, 30)
        val end = LocalTime.of(6, 15)
        every { upsert.execute(any(), any()) } answers { secondArg() }
        val request =
            UpsertPreferencesRequest(
                listOf(
                    UpsertPreferenceRequest(
                        eventType = NotificationEventType.PAYMENT_DUE,
                        channel = NotificationChannel.SMS,
                        enabled = false,
                        quietHoursStart = start,
                        quietHoursEnd = end,
                    ),
                ),
            )

        val response = resource(pathUserId, upsert = upsert).upsert(pathUserId, request)

        assertEquals(200, response.status)
        verify(exactly = 1) {
            upsert.execute(
                pathUserId,
                listOf(
                    NotificationPreference(
                        userId = pathUserId,
                        eventType = NotificationEventType.PAYMENT_DUE,
                        channel = NotificationChannel.SMS,
                        enabled = false,
                        quietHoursStart = start,
                        quietHoursEnd = end,
                    ),
                ),
            )
        }
    }

    @Test
    fun togglesEnabledAndReturnsOk() {
        val toggle = mockk<TogglePreferenceUseCase>()
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000c203")
        every { toggle.execute(any(), any(), any(), any()) } returns
            NotificationPreference(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, enabled = false)

        val response =
            resource(userId, toggle = toggle).toggle(
                userId,
                NotificationEventType.TEST_REMINDER,
                NotificationChannel.EMAIL,
                TogglePreferenceRequest(enabled = false),
            )

        assertEquals(200, response.status)
        verify(exactly = 1) {
            toggle.execute(userId, NotificationEventType.TEST_REMINDER, NotificationChannel.EMAIL, false)
        }
    }

    @Test
    fun unitRejectsEveryNonOwnerBeforeAnyUseCaseRuns() {
        val upsert = mockk<UpsertPreferencesUseCase>()
        val get = mockk<GetPreferenceMatrixUseCase>()
        val toggle = mockk<TogglePreferenceUseCase>()
        val targetId = UUID.fromString("00000000-0000-0000-0000-00000000c204")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000c205")
        val upsertRequest =
            UpsertPreferencesRequest(listOf(UpsertPreferenceRequest(NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL)))
        val toggleRequest = TogglePreferenceRequest(false)

        val nonJwtIdentity =
            mockk<SecurityIdentity> {
                every { principal } returns Principal { targetId.toString() }
            }
        val callers =
            listOf(
                identityMock(otherId.toString()),
                identityMock("not-a-uuid"),
                identityMock(null),
                nonJwtIdentity,
            )

        callers.forEach { identity ->
            val resource = PreferenceResource(upsert, get, toggle, identity)
            assertThrows<ForbiddenException> { resource.list(targetId) }
            assertThrows<ForbiddenException> { resource.upsert(targetId, upsertRequest) }
            assertThrows<ForbiddenException> {
                resource.toggle(targetId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, toggleRequest)
            }
        }

        verify(exactly = 0) { get.execute(any()) }
        verify(exactly = 0) { upsert.execute(any(), any()) }
        verify(exactly = 0) { toggle.execute(any(), any(), any(), any()) }
    }

    @Test
    fun ownerOfAnyRoleCanListUpsertAndToggleOverHttp() {
        listOf("STUDENT", "INSTRUCTOR", "ADMIN").forEach { role ->
            val owner = newUser()
            val token = token(owner.toString(), role)

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body(upsertBody(NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = true))
                .`when`()
                .put(base(owner))
                .then()
                .statusCode(200)
                .body("[0].userId", equalTo(owner.toString()))
            assertTrue(probe.receive(owner).size == 1, "$role upsert publishes one preference.updated event")

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body("""{"enabled":false}""")
                .`when`()
                .put("${base(owner)}/PAYMENT_DUE/EMAIL")
                .then()
                .statusCode(200)
                .body("enabled", equalTo(false))
            assertEquals(1, probe.receive(owner).size, "$role toggle publishes one preference.updated event")

            given()
                .auth()
                .oauth2(token)
                .`when`()
                .get(base(owner))
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].eventType", equalTo("PAYMENT_DUE"))
                .body("[0].enabled", equalTo(false))
        }
    }

    @Test
    fun anyCallerTargetingAnotherAccountGets403AndNothingChanges() {
        val victim = newUser()
        seed(victim)
        val before = repository.findAllForUser(victim)
        assertEquals(1, before.size)

        listOf("STUDENT", "INSTRUCTOR", "ADMIN").forEach { role ->
            val caller = newUser()
            val token = token(caller.toString(), role)

            given()
                .auth()
                .oauth2(token)
                .`when`()
                .get(base(victim))
                .then()
                .statusCode(403)

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body(upsertBody(NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = false))
                .`when`()
                .put(base(victim))
                .then()
                .statusCode(403)

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body("""{"enabled":false}""")
                .`when`()
                .put("${base(victim)}/PAYMENT_DUE/EMAIL")
                .then()
                .statusCode(403)

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body("""{"enabled":false}""")
                .`when`()
                .put("${base(victim)}/TEST_REMINDER/SMS")
                .then()
                .statusCode(403)

            assertEquals(before, repository.findAllForUser(victim), "$role caller left the victim rows unchanged")
            assertTrue(repository.findAllForUser(caller).isEmpty(), "$role caller created no rows")
        }
        assertTrue(probe.receive(victim).isEmpty(), "rejected writes published no preference.updated event")
    }

    @Test
    fun nonUuidSubjectGets403OnAllRoutesAndNothingChanges() {
        val target = newUser()
        seed(target)
        val before = repository.findAllForUser(target)
        val token = token("not-a-uuid", "ADMIN")

        given()
            .auth()
            .oauth2(token)
            .`when`()
            .get(base(target))
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body(upsertBody(NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = false))
            .`when`()
            .put(base(target))
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token)
            .contentType(ContentType.JSON)
            .body("""{"enabled":false}""")
            .`when`()
            .put("${base(target)}/PAYMENT_DUE/EMAIL")
            .then()
            .statusCode(403)

        assertEquals(before, repository.findAllForUser(target))
        assertTrue(probe.receive(target).isEmpty())
    }

    @Test
    fun unauthenticatedInvalidAndSubjectlessTokensGet401AndNothingChanges() {
        val target = newUser()
        seed(target)
        val before = repository.findAllForUser(target)
        val tokens =
            listOf<String?>(
                null,
                "not.a.jwt",
                token(null, "ADMIN"),
                token(target.toString(), "STUDENT") + "tampered",
            )

        tokens.forEach { bearer ->
            fun request() = given().apply { if (bearer != null) auth().oauth2(bearer) }

            request()
                .`when`()
                .get(base(target))
                .then()
                .statusCode(401)
            request()
                .contentType(ContentType.JSON)
                .body(upsertBody(NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = false))
                .`when`()
                .put(base(target))
                .then()
                .statusCode(401)
            request()
                .contentType(ContentType.JSON)
                .body("""{"enabled":false}""")
                .`when`()
                .put("${base(target)}/PAYMENT_DUE/EMAIL")
                .then()
                .statusCode(401)
        }

        assertEquals(before, repository.findAllForUser(target))
        assertTrue(probe.receive(target).isEmpty())
    }

    private fun newUser(): UUID = UUID.randomUUID().also { userIds += it }

    private fun seed(userId: UUID) {
        QuarkusTransaction.requiringNew().run {
            repository.upsert(
                NotificationPreference(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = true),
            )
        }
    }

    private fun base(userId: UUID) = "/api/v1/users/$userId/preferences"

    private fun upsertBody(
        eventType: NotificationEventType,
        channel: NotificationChannel,
        enabled: Boolean,
    ) = """{"preferences":[{"eventType":"$eventType","channel":"$channel","enabled":$enabled}]}"""

    private fun token(
        subject: String?,
        role: String,
    ): String {
        val builder = Jwt.issuer("user-service").groups(setOf(role)).expiresIn(Duration.ofMinutes(5))
        if (subject != null) builder.subject(subject)
        return builder.sign()
    }

    private fun resource(
        callerId: UUID,
        upsert: UpsertPreferencesUseCase = mockk(),
        get: GetPreferenceMatrixUseCase = mockk(),
        toggle: TogglePreferenceUseCase = mockk(),
    ) = PreferenceResource(upsert, get, toggle, identityMock(callerId.toString()))

    private fun identityMock(subject: String?): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk { every { principal } returns principalJwt }
    }
}

/** Private queue on dpp.events for preference.updated, read with the broker admin user. */
private class PreferenceEventProbe : AutoCloseable {
    private val mapper = ObjectMapper()
    private val connection =
        ConnectionFactory()
            .apply {
                host = "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }.newConnection()
    private val channel = connection.createChannel()
    private val queue = channel.queueDeclare("", false, true, true, null).queue

    init {
        channel.queueBind(queue, "dpp.events", "preference.updated")
    }

    /** Payload user ids of events that arrive for [userId] within the wait window. */
    fun receive(
        userId: UUID,
        windowMs: Long = 2_000,
    ): List<UUID> {
        val seen = mutableListOf<UUID>()
        val deadline = System.currentTimeMillis() + windowMs
        while (System.currentTimeMillis() < deadline) {
            val got = channel.basicGet(queue, true)
            if (got == null) {
                Thread.sleep(100)
                continue
            }
            val id = UUID.fromString(mapper.readTree(got.body)["payload"]["userId"].asText())
            if (id == userId) seen += id
        }
        return seen
    }

    override fun close() {
        runCatching { connection.close() }
    }
}
