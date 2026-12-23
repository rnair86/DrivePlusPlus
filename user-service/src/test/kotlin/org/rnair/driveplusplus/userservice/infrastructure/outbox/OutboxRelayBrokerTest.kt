package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import com.rnair.drivingplusplus.outbox.RabbitMqOutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.TestProfile
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.application.usecase.InstructorRegisteredPayload
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructor
import org.rnair.driveplusplus.userservice.application.usecase.RegisterInstructorCommand
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudent
import org.rnair.driveplusplus.userservice.application.usecase.RegisterStudentCommand
import org.rnair.driveplusplus.userservice.application.usecase.StudentRegisteredPayload
import org.rnair.driveplusplus.userservice.application.usecase.UpdateAccountStatus
import org.rnair.driveplusplus.userservice.application.usecase.UserStatusChangedPayload
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.web.api.UserServiceTestFixtures
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Optional
import java.util.UUID

/** Runs against the real RabbitMQ (through TestRabbitProxy), a disposable exchange and a disposable schema. */
@QuarkusTest
@TestProfile(OutboxBrokerTestProfile::class)
class OutboxRelayBrokerTest {
    @Inject lateinit var relay: OutboxRelay

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var registerStudent: RegisterStudent

    @Inject lateinit var registerInstructor: RegisterInstructor

    @Inject lateinit var updateStatus: UpdateAccountStatus

    @Inject lateinit var fixtures: UserServiceTestFixtures

    @Inject lateinit var support: OutboxTestSupport

    private lateinit var probe: BrokerProbe
    private val eventIds = mutableListOf<UUID>()
    private val userIds = mutableListOf<UUID>()

    @BeforeEach
    fun setUp() {
        startProxy()
        probe = BrokerProbe(ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java))
    }

    @AfterEach
    fun tearDown() {
        runAllCleanups(
            { startProxy() },
            { if (::probe.isInitialized) probe.close() },
            { support.deleteOutbox(eventIds) },
            { support.deleteUsers(userIds) },
        )
    }

    private fun registerStudent(): UUID {
        val email = "relay-student-${UUID.randomUUID()}@example.com"
        val id =
            registerStudent
                .execute(
                    RegisterStudentCommand(email, "pw", "Sam", "Student", null, LocalDate.of(1999, 1, 1), null),
                ).profile.userId.value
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
        userIds += listOf(student.profile.userId.value, instructor.profile.userId.value, user.id.value)
        updateStatus.execute(user.id, AccountStatus.SUSPENDED)

        val studentEvent =
            support
                .eventIdsByPayload(
                    "studentId",
                    student.profile.userId.value
                        .toString(),
                ).single()
        val instructorEvent =
            support
                .eventIdsByPayload(
                    "instructorId",
                    instructor.profile.userId.value
                        .toString(),
                ).single()
        val statusEvent = support.eventIdsByPayload("userId", user.id.value.toString()).single()
        eventIds += listOf(studentEvent, instructorEvent, statusEvent)

        assertTrue(relay.drain() >= 3)

        listOf(
            Triple(
                studentEvent,
                "user.student.registered",
                StudentRegisteredPayload(student.profile.userId.value, studentEmail, "Sam", "Student"),
            ),
            Triple(
                instructorEvent,
                "user.instructor.registered",
                InstructorRegisteredPayload(instructor.profile.userId.value, instructorEmail, "Ida", "Instructor"),
            ),
            Triple(statusEvent, "user.status.changed", UserStatusChangedPayload(user.id.value, "ACTIVE", "SUSPENDED")),
        ).forEach { (eventId, type, payload) ->
            val copies = probe.receive(eventId)
            assertEquals(1, copies.size, "$type delivered once")
            val received = copies.single()
            assertEquals(type, received.routingKey)
            assertEquals(2, received.deliveryMode, "$type persistent")
            assertEquals("application/json", received.contentType)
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
    fun brokerOutageLeavesEventPendingAndRecoveryDeliversItOnceWithFullContract() {
        val eventId = registerStudent()
        TestRabbitProxy.stop()

        assertEquals(0, relay.drain())
        assertEquals(0, relay.drain())

        val during = support.row(eventId)
        assertEquals(false, during[0], "still pending during outage")
        assertEquals(2, (during[1] as Number).toInt(), "each failed tick counted")
        assertEquals("ConnectException", during[2])

        startProxy()
        assertTrue(probe.receive(eventId, timeoutMs = 3_000).isEmpty(), "failed attempts left nothing buffered to deliver late")
        assertEquals(1, relay.drain())

        val received = probe.receive(eventId).single()
        assertRecoveredContract(eventId, received)
        assertEquals(true, support.row(eventId)[0])
    }

    @Test
    fun restartedRelayDeliversEventLeftPendingByAnOutage() {
        val eventId = registerStudent()
        TestRabbitProxy.stop()
        assertEquals(0, relay.drain())
        assertEquals(false, support.row(eventId)[0])

        // A new instance has no memory of the earlier send. Only the database row survives.
        val restartedSender = newSender()
        try {
            val restarted =
                OutboxRelay(repository, restartedSender, SendEveryEvent(), mapper, Duration.ofSeconds(10), 50, Duration.ZERO, Duration.ZERO)
            startProxy()
            assertEquals(1, restarted.drain())

            assertRecoveredContract(eventId, probe.receive(eventId).single())
            assertEquals(true, support.row(eventId)[0])
        } finally {
            restartedSender.close()
        }
    }

    @Test
    fun senderStartedDuringOutageFailsBoundedThenRecoversWithoutRestart() {
        val eventId = registerStudent()
        TestRabbitProxy.stop()
        val coldStart = newSender()

        try {
            val started = System.nanoTime()
            val failed = runCatching { coldStart.send(envelopeFor(eventId)).get() }
            assertTrue(failed.isFailure, "cold start with the broker down fails")
            assertTrue(Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(5), "failure is bounded")

            startProxy()
            coldStart.send(envelopeFor(eventId)).get()

            assertRecoveredContract(eventId, probe.receive(eventId).single())
        } finally {
            coldStart.close()
        }
    }

    private fun newSender(clientName: String = "outbox-test"): RabbitMqOutboxSender {
        val config = ConfigProvider.getConfig()

        fun <T> value(
            key: String,
            type: Class<T>,
        ) = config.getValue("dpp.outbox.rabbitmq.$key", type)
        return RabbitMqOutboxSender(
            value("host", String::class.java),
            value("port", Int::class.javaObjectType),
            value("username", String::class.java),
            value("password", String::class.java),
            value("exchange", String::class.java),
            Optional.of(clientName),
            "unused-application-name",
            Duration.ofSeconds(3),
        )
    }

    private fun envelopeFor(eventId: UUID): EventEnvelope<*> {
        val row = support.row(eventId)
        return EventEnvelope(
            eventId = eventId,
            eventType = "user.student.registered",
            source = "identity-service",
            payload = mapper.readTree(row[3] as String),
        )
    }

    private fun assertRecoveredContract(
        eventId: UUID,
        received: ReceivedMessage,
    ) {
        assertEquals("user.student.registered", received.routingKey)
        assertEquals(2, received.deliveryMode, "persistent")
        assertEquals("application/json", received.contentType)
        assertEquals(eventId.toString(), received.json["eventId"].asText())
        assertEquals(
            setOf("eventId", "eventType", "occurredAt", "version", "source", "correlationId", "payload"),
            received.json
                .fieldNames()
                .asSequence()
                .toSet(),
        )
        assertEquals("user.student.registered", received.json["eventType"].asText())
        assertEquals("identity-service", received.json["source"].asText())
        assertEquals(
            setOf("studentId", "email", "firstName", "lastName"),
            received.json["payload"]
                .fieldNames()
                .asSequence()
                .toSet(),
        )
    }

    private fun startProxy() = TestRabbitProxy.start(ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.port", Int::class.java))
}
