package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.application.usecase.InstructorRegisteredPayload
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorUseCase
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentUseCase
import org.rnair.driveplusplus.userservice.application.usecase.StudentRegisteredPayload
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatusUseCase
import org.rnair.driveplusplus.userservice.application.usecase.UserStatusChangedPayload
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.web.api.UserServiceTestFixtures
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Runs against the real RabbitMQ (through TestRabbitProxy) and the real dpp.events exchange. */
@QuarkusTest
@TestProfile(OutboxBrokerTestProfile::class)
class OutboxRelayBrokerTest {
    @Inject lateinit var relay: OutboxRelay

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var registerStudent: RegisterStudentUseCase

    @Inject lateinit var registerInstructor: RegisterInstructorUseCase

    @Inject lateinit var updateStatus: UpdateAccountStatusUseCase

    @Inject lateinit var fixtures: UserServiceTestFixtures

    @Inject lateinit var support: OutboxTestSupport

    private lateinit var probe: BrokerProbe
    private val eventIds = mutableListOf<UUID>()
    private val userIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        startProxy()
        probe = BrokerProbe()
        // Other tests commit events and leave them pending. Deliver them so they cannot sit ahead of this test's rows.
        while (relay.drain() > 0) Unit
    }

    @AfterEach
    fun tearDown() {
        startProxy()
        probe.close()
        support.deleteOutbox(eventIds)
        support.deleteUsers(userIds)
    }

    private fun registerStudent(): UUID {
        val email = "relay-student-${UUID.randomUUID()}@example.com"
        val id =
            registerStudent
                .execute(
                    RegisterStudentCommand(email, "pw", "Sam", "Student", null, LocalDate.of(1999, 1, 1), null),
                ).userId.value
        userIds += id
        return support.eventIdsByPayload("studentId", id.toString()).single().also { eventIds += it }
    }

    @Test
    fun relaysAllThreeEventTypesWithOriginalIdRoutingKeyAndContract() {
        val studentEmail = "relay-student-${UUID.randomUUID()}@example.com"
        val student =
            registerStudent.execute(
                RegisterStudentCommand(studentEmail, "pw", "Sam", "Student", null, LocalDate.of(1999, 1, 1), null),
            )
        val instructorEmail = "relay-instructor-${UUID.randomUUID()}@example.com"
        val instructor =
            registerInstructor.execute(
                RegisterInstructorCommand(instructorEmail, "pw", "Ida", "Instructor", null, null, 3, listOf("city"), null),
            )
        val user = fixtures.createUser(UserRole.STUDENT)
        userIds += listOf(student.userId.value, instructor.userId.value, user.id.value)
        updateStatus.execute(user.id, AccountStatus.SUSPENDED)

        val studentEvent = support.eventIdsByPayload("studentId", student.userId.value.toString()).single()
        val instructorEvent = support.eventIdsByPayload("instructorId", instructor.userId.value.toString()).single()
        val statusEvent = support.eventIdsByPayload("userId", user.id.value.toString()).single()
        eventIds += listOf(studentEvent, instructorEvent, statusEvent)

        assertTrue(relay.drain() >= 3)

        listOf(
            Triple(studentEvent, "user.student.registered", StudentRegisteredPayload(student.userId.value, studentEmail, "Sam", "Student")),
            Triple(
                instructorEvent,
                "user.instructor.registered",
                InstructorRegisteredPayload(instructor.userId.value, instructorEmail, "Ida", "Instructor"),
            ),
            Triple(statusEvent, "user.status.changed", UserStatusChangedPayload(user.id.value, "ACTIVE", "SUSPENDED")),
        ).forEach { (eventId, type, payload) ->
            val copies = probe.receive(eventId)
            assertEquals(1, copies.size, "$type delivered once")
            val received = copies.single()
            assertEquals(type, received.routingKey)
            assertEquals(eventId.toString(), received.json["eventId"].asText())
            val sentAt = Instant.parse(received.json["occurredAt"].asText())
            assertTrue(Duration.between(sentAt, Instant.now()).abs() < Duration.ofMinutes(5))
            // The direct publish path serialized this typed envelope. The relayed message must have the same JSON shape.
            val original =
                EventEnvelope(eventId = eventId, eventType = type, occurredAt = sentAt, source = "identity-service", payload = payload)
            assertEquals(JsonObject.mapFrom(original), JsonObject(received.json.toString()), "$type contract")
            val row = support.row(eventId)
            assertEquals(true, row[0], "$type marked published")
            assertEquals(1, (row[1] as Number).toInt())
            assertNull(row[2])
        }
    }

    @Test
    fun brokerOutageLeavesEventPendingAndRecoveryDeliversItWithOriginalId() {
        val eventId = registerStudent()
        TestRabbitProxy.stop()

        assertEquals(0, relay.drain())
        assertEquals(0, relay.drain())

        val during = support.row(eventId)
        assertEquals(false, during[0], "still pending during outage")
        assertEquals(2, (during[1] as Number).toInt(), "each failed tick counted")
        assertEquals("TimeoutException", during[2])

        startProxy()
        awaitDrain(relay)

        val copies = probe.receive(eventId)
        assertFalse(copies.isEmpty(), "delivered after recovery")
        copies.forEach { assertEquals(eventId.toString(), it.json["eventId"].asText()) }
        assertEquals(true, support.row(eventId)[0])
    }

    @Test
    fun restartedRelayDeliversEventLeftPendingByAnOutage() {
        val eventId = registerStudent()
        TestRabbitProxy.stop()
        assertEquals(0, relay.drain())
        assertEquals(false, support.row(eventId)[0])

        // A new instance has no memory of the earlier send. Only the database row survives.
        val restarted = OutboxRelay(repository, sender, mapper, Duration.ofSeconds(10), 50)
        startProxy()
        awaitDrain(restarted)

        val copies = probe.receive(eventId)
        assertFalse(copies.isEmpty(), "delivered after recovery")
        copies.forEach { assertEquals(eventId.toString(), it.json["eventId"].asText()) }
        assertEquals(true, support.row(eventId)[0])
    }

    private fun startProxy() =
        TestRabbitProxy.start(ConfigProvider.getConfig().getValue("mp.messaging.outgoing.dpp-events-out.port", Int::class.java))

    private fun awaitDrain(target: OutboxRelay) {
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            if (target.drain() > 0) return
            Thread.sleep(500)
        }
        error("relay did not deliver after the broker recovered")
    }
}
