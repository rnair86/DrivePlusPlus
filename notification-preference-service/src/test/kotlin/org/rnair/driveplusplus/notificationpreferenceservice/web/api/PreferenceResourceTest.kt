package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import com.rabbitmq.client.GetResponse
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import com.rnair.drivingplusplus.outbox.OutboxRelay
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
import org.eclipse.microprofile.config.ConfigProvider
import org.eclipse.microprofile.jwt.JsonWebToken
import org.hamcrest.CoreMatchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.GetPreferenceMatrixUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreference
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferences
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.TogglePreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferenceRequest
import org.rnair.driveplusplus.notificationpreferenceservice.web.dtos.UpsertPreferencesRequest
import java.security.Principal
import java.time.Duration
import java.time.LocalTime
import java.util.UUID

class PreferenceResourceTest {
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
        val upsert = mockk<UpsertPreferences>()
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
        val toggle = mockk<TogglePreference>()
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
    fun rejectsEveryNonOwnerBeforeAnyUseCaseRuns() {
        val upsert = mockk<UpsertPreferences>()
        val get = mockk<GetPreferenceMatrixUseCase>()
        val toggle = mockk<TogglePreference>()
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
                identityMock(targetId.toString().uppercase()),
                identityMock("0-0-0-0-c204"),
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

    private fun resource(
        callerId: UUID,
        upsert: UpsertPreferences = mockk(),
        get: GetPreferenceMatrixUseCase = mockk(),
        toggle: TogglePreference = mockk(),
    ) = PreferenceResource(upsert, get, toggle, identityMock(callerId.toString()))

    private fun identityMock(subject: String?): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk { every { principal } returns principalJwt }
    }
}

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = DisposableExchangeResource::class, restrictToAnnotatedClass = true)
class PreferenceResourceHttpTest {
    @Inject
    lateinit var repository: NotificationPreferenceRepository

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var relay: OutboxRelay

    private val userIds = mutableListOf<UUID>()
    private lateinit var probe: PreferenceEventProbe

    @BeforeEach
    fun openProbe() {
        // Rows left by other tests would be relayed into this test's probe.
        QuarkusTransaction.requiringNew().run { entityManager.createNativeQuery("DELETE FROM outbox_events").executeUpdate() }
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
    fun ownerOfAnyRoleCanListUpsertAndToggle() {
        listOf("STUDENT", "INSTRUCTOR", "ADMIN").forEach { role ->
            val owner = newUser()
            val token = token(owner.toString(), role)

            given()
                .auth()
                .oauth2(token)
                .contentType(ContentType.JSON)
                .body(upsertBody(enabled = true))
                .`when`()
                .put(base(owner))
                .then()
                .statusCode(200)
                .body("[0].userId", equalTo(owner.toString()))
            assertEquals(listOf("preference.updated" to owner), relayed(expected = 1), "$role upsert event")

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
            assertEquals(listOf("preference.updated" to owner), relayed(expected = 1), "$role toggle event")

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
            assertAllRoutesForbidden(token(caller.toString(), role), victim)
            assertTrue(repository.findAllForUser(caller).isEmpty(), "$role caller created no rows")
        }

        assertEquals(before, repository.findAllForUser(victim))
        assertTrue(relayed(expected = 0).isEmpty(), "rejected writes published no event")
    }

    @Test
    fun nonUuidSubjectGets403AndNothingChanges() {
        val target = newUser()
        seed(target)
        val before = repository.findAllForUser(target)

        assertAllRoutesForbidden(token("not-a-uuid", "ADMIN"), target)

        assertEquals(before, repository.findAllForUser(target))
        assertTrue(relayed(expected = 0).isEmpty())
    }

    @Test
    fun noncanonicalSpellingsOfTheOwnerIdGet403AndNothingChanges() {
        val random = UUID.randomUUID()
        val target =
            UUID(
                random.mostSignificantBits and 0x0fff_ffff_ffff_ffffL,
                (random.leastSignificantBits and -16L) or 0xaL,
            ).also { userIds += it }
        val uppercase = target.toString().uppercase()
        val shortSegment = target.toString().removePrefix("0")
        assertNotEquals(target.toString(), uppercase)
        assertNotEquals(target.toString(), shortSegment)
        assertEquals(target, UUID.fromString(uppercase))
        assertEquals(target, UUID.fromString(shortSegment))
        seed(target)
        val before = repository.findAllForUser(target)

        assertAllRoutesForbidden(token(uppercase, "STUDENT"), target)
        assertAllRoutesForbidden(token(shortSegment, "STUDENT"), target)

        assertEquals(before, repository.findAllForUser(target))
        assertTrue(relayed(expected = 0).isEmpty())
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
                .body(upsertBody(enabled = false))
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
        assertTrue(relayed(expected = 0).isEmpty())
    }

    @Test
    fun adminSnapshotRepublishesEveryStoredRowWithItsRevisionAndNonAdminsAreRejected() {
        val owner = newUser()
        val other = newUser()
        val ownerToken = token(owner.toString(), "STUDENT")
        given()
            .auth()
            .oauth2(
                ownerToken,
            ).contentType(ContentType.JSON)
            .body(upsertBody(enabled = true))
            .`when`()
            .put(base(owner))
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(
                ownerToken,
            ).contentType(
                ContentType.JSON,
            ).body("""{"enabled":false}""")
            .`when`()
            .put("${base(owner)}/PAYMENT_DUE/EMAIL")
            .then()
            .statusCode(200)
        seed(other)
        assertEquals(2, relayedPayloads(expected = 2).size)

        given()
            .auth()
            .oauth2(ownerToken)
            .`when`()
            .post(snapshotPath)
            .then()
            .statusCode(403)
        given()
            .`when`()
            .post(snapshotPath)
            .then()
            .statusCode(401)

        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .`when`()
            .post(snapshotPath)
            .then()
            .statusCode(200)

        val snapshot =
            relayedPayloads(expected = 2).map { it.second }.filter {
                it["userId"].asText() in
                    setOf(owner.toString(), other.toString())
            }
        val ownerEvent = snapshot.single { it["userId"].asText() == owner.toString() }
        assertEquals(2L, ownerEvent["revision"].asLong())
        assertEquals(false, ownerEvent["enabled"].asBoolean())
        assertEquals(1L, snapshot.single { it["userId"].asText() == other.toString() }["revision"].asLong())
    }

    private fun relayed(expected: Int): List<Pair<String, UUID>> {
        drain()
        return probe.receive(expected)
    }

    private fun relayedPayloads(expected: Int): List<Pair<String, com.fasterxml.jackson.databind.JsonNode>> {
        drain()
        return probe.receivePayloads(expected)
    }

    private fun drain() {
        while (relay.drain() > 0) Unit
    }

    private fun assertAllRoutesForbidden(
        bearer: String,
        target: UUID,
    ) {
        given()
            .auth()
            .oauth2(bearer)
            .`when`()
            .get(base(target))
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(bearer)
            .contentType(ContentType.JSON)
            .body(upsertBody(enabled = false))
            .`when`()
            .put(base(target))
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(bearer)
            .contentType(ContentType.JSON)
            .body("""{"enabled":false}""")
            .`when`()
            .put("${base(target)}/PAYMENT_DUE/EMAIL")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(bearer)
            .contentType(ContentType.JSON)
            .body("""{"enabled":false}""")
            .`when`()
            .put("${base(target)}/TEST_REMINDER/SMS")
            .then()
            .statusCode(403)
    }

    private fun newUser(): UUID = UUID.randomUUID().also { userIds += it }

    private fun seed(userId: UUID) {
        QuarkusTransaction.requiringNew().run {
            repository.upsert(
                NotificationPreference(userId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL, enabled = true),
            )
        }
    }

    private val snapshotPath = "/api/v1/preferences/snapshot"

    private fun base(userId: UUID) = "/api/v1/users/$userId/preferences"

    private fun upsertBody(enabled: Boolean) = """{"preferences":[{"eventType":"PAYMENT_DUE","channel":"EMAIL","enabled":$enabled}]}"""

    private fun token(
        subject: String?,
        role: String,
    ): String {
        val builder = Jwt.issuer("user-service").groups(setOf(role)).expiresIn(Duration.ofMinutes(5))
        if (subject != null) builder.subject(subject)
        return builder.sign()
    }
}

/** Private queue bound to every routing key on the disposable test exchange, read with the broker admin user. */
internal class PreferenceEventProbe : AutoCloseable {
    private val mapper = ObjectMapper()
    private val connection =
        ConnectionFactory()
            .apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                username = "admin_user"
                password = "AdminPassword123"
            }.newConnection()
    private val channel = connection.createChannel()
    private val queue = channel.queueDeclare("", false, true, true, null).queue

    init {
        val exchange = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java)
        channel.queueBind(queue, exchange, "#")
    }

    /**
     * Routing key and payload user id of every event that arrives. With expected > 0 it waits up to timeoutMs for
     * that many, then settleMs more for extras. With expected = 0 it just watches for settleMs.
     */
    fun receive(
        expected: Int,
        timeoutMs: Long = 10_000,
        settleMs: Long = 2_000,
    ): List<Pair<String, UUID>> =
        receivePayloads(expected, timeoutMs, settleMs).map {
            it.first to
                UUID.fromString(it.second["userId"].asText())
        }

    fun receivePayloads(
        expected: Int,
        timeoutMs: Long = 10_000,
        settleMs: Long = 2_000,
    ): List<Pair<String, com.fasterxml.jackson.databind.JsonNode>> {
        val seen = mutableListOf<Pair<String, com.fasterxml.jackson.databind.JsonNode>>()
        var deadline = System.currentTimeMillis() + if (expected == 0) settleMs else timeoutMs
        var settling = expected == 0
        while (System.currentTimeMillis() < deadline) {
            val got = channel.basicGet(queue, true)
            if (got == null) {
                Thread.sleep(100)
                continue
            }
            seen += got.envelope.routingKey to mapper.readTree(got.body)["payload"]
            if (!settling && seen.size >= expected) {
                settling = true
                deadline = System.currentTimeMillis() + settleMs
            }
        }
        return seen
    }

    /** The next whole message, for checks on routing and message properties. */
    fun next(timeoutMs: Long = 10_000): GetResponse? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            channel.basicGet(queue, true)?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    override fun close() {
        runCatching { connection.close() }
    }
}
