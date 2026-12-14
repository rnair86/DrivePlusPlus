package org.rnair.driveplusplus.appointmentservice.web.api

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.jwt.build.Jwt
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.appointmentservice.infrastructure.messaging.AppointmentDisposableInfrastructureResource
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = AppointmentDisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class AppointmentSecurityHttpTest {
    @Inject
    lateinit var entityManager: EntityManager

    private val appointmentIds = mutableListOf<UUID>()
    private val slotIds = mutableListOf<UUID>()
    private var slotCounter = 0

    @AfterEach
    fun cleanup() {
        if (appointmentIds.isEmpty() && slotIds.isEmpty()) return
        QuarkusTransaction.requiringNew().run {
            appointmentIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM appointments WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
            slotIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM instructor_availability WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
        }
        appointmentIds.clear()
        slotIds.clear()
    }

    @Test
    fun anonymousCallsReturn401AndLeaveDataUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e180a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e180b")
        val appointmentId = createAppointmentAsAdmin(studentId, instructorId)

        given()
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .get("/api/v1/appointments")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .put("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .delete("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .post("/api/v1/appointments/$appointmentId/complete")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .post("/api/v1/availability")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .get("/api/v1/availability?instructorId=$instructorId")
            .then()
            .statusCode(401)

        assertEquals("CONFIRMED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(1, count("SELECT COUNT(*) FROM appointments WHERE student_id = ?1", studentId))
    }

    @Test
    fun invalidTokensReturn401AndLeaveDataUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e181a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e181b")
        val appointmentId = createAppointmentAsAdmin(studentId, instructorId)
        val bearers =
            listOf(
                "not.a.jwt",
                Jwt
                    .issuer("user-service")
                    .groups(setOf("ADMIN"))
                    .expiresIn(Duration.ofMinutes(5))
                    .sign(),
                tamper(token(UUID.randomUUID().toString(), "ADMIN")),
            )
        bearers.forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(bookBody(studentId, instructorId))
                .`when`()
                .post("/api/v1/appointments")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/appointments?studentId=$studentId")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .delete("/api/v1/appointments/$appointmentId")
                .then()
                .statusCode(401)
        }

        assertEquals("CONFIRMED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(1, count("SELECT COUNT(*) FROM appointments WHERE student_id = ?1", studentId))
    }

    @Test
    fun forbiddenCallsReturn403AndLeaveDataUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e182a")
        val otherStudentId = UUID.fromString("00000000-0000-0000-0000-0000000e182b")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e182c")
        val otherInstructorId = UUID.fromString("00000000-0000-0000-0000-0000000e182d")
        val appointmentId = createAppointmentAsAdmin(studentId, instructorId)
        val startBefore = storedText("SELECT start_at::text FROM appointments WHERE id = ?1", appointmentId)
        val instructorSlotsBefore = count("SELECT COUNT(*) FROM instructor_availability WHERE instructor_id = ?1", instructorId)
        val otherInstructorSlotsBefore =
            count("SELECT COUNT(*) FROM instructor_availability WHERE instructor_id = ?1", otherInstructorId)

        val student = token(studentId.toString(), "STUDENT")
        val otherStudent = token(otherStudentId.toString(), "STUDENT")
        val instructor = token(instructorId.toString(), "INSTRUCTOR")
        val otherInstructor = token(otherInstructorId.toString(), "INSTRUCTOR")

        // Booking: students only for self, instructors never.
        given()
            .auth()
            .oauth2(otherStudent)
            .contentType(ContentType.JSON)
            .body(bookBody(studentId, instructorId))
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .contentType(ContentType.JSON)
            .body(bookBody(instructorId, instructorId))
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token(studentId.toString().uppercase(), "STUDENT"))
            .contentType(ContentType.JSON)
            .body(bookBody(studentId, instructorId))
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(403)

        // Reschedule/cancel: only the owning student (or admin); instructors are denied even when assigned.
        listOf(otherStudent, instructor, otherInstructor).forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"startAt":"2026-12-01T14:00:00Z","endAt":"2026-12-01T15:00:00Z"}""")
                .`when`()
                .put("/api/v1/appointments/$appointmentId")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .delete("/api/v1/appointments/$appointmentId")
                .then()
                .statusCode(403)
        }

        // Complete: only admin or the assigned instructor; the student on the appointment is denied.
        listOf(student, otherStudent, otherInstructor).forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .post("/api/v1/appointments/$appointmentId/complete")
                .then()
                .statusCode(403)
        }

        // Availability definition: instructors only for self, students never.
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body(availabilityBody(instructorId))
            .`when`()
            .post("/api/v1/availability")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .contentType(ContentType.JSON)
            .body(availabilityBody(otherInstructorId))
            .`when`()
            .post("/api/v1/availability")
            .then()
            .statusCode(403)

        assertEquals("CONFIRMED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(startBefore, storedText("SELECT start_at::text FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(1, count("SELECT COUNT(*) FROM appointments WHERE student_id = ?1", studentId))
        assertEquals(instructorSlotsBefore, count("SELECT COUNT(*) FROM instructor_availability WHERE instructor_id = ?1", instructorId))
        assertEquals(
            otherInstructorSlotsBefore,
            count("SELECT COUNT(*) FROM instructor_availability WHERE instructor_id = ?1", otherInstructorId),
        )
        assertEquals(
            1L,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = (SELECT id::text FROM appointments WHERE id = ?1)",
                appointmentId,
            ),
        )
    }

    @Test
    fun listsAreScopedToTheCaller() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e183a")
        val otherStudentId = UUID.fromString("00000000-0000-0000-0000-0000000e183b")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e183c")
        val otherInstructorId = UUID.fromString("00000000-0000-0000-0000-0000000e183d")
        val ownForStudent = createAppointmentAsAdmin(studentId, instructorId)
        val ownForInstructor = createAppointmentAsAdmin(otherStudentId, instructorId)
        val unrelated = createAppointmentAsAdmin(otherStudentId, otherInstructorId)

        val student = token(studentId.toString(), "STUDENT")
        val listedByStudent =
            given()
                .auth()
                .oauth2(student)
                .`when`()
                .get("/api/v1/appointments")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList<String>("id")
        val tracked = listOf(ownForStudent, ownForInstructor, unrelated).map(UUID::toString)
        assertEquals(listOf(ownForStudent.toString()), listedByStudent.map { it.lowercase() }.filter { it in tracked })
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .get("/api/v1/appointments?studentId=$otherStudentId")
            .then()
            .statusCode(403)

        val instructor = token(instructorId.toString(), "INSTRUCTOR")
        val listedByInstructor =
            given()
                .auth()
                .oauth2(instructor)
                .`when`()
                .get("/api/v1/appointments")
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList<String>("id")
        assertEquals(2, listedByInstructor.size)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .get("/api/v1/appointments?instructorId=$otherInstructorId")
            .then()
            .statusCode(403)

        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/appointments?studentId=$studentId")
            .then()
            .statusCode(200)
        // Roleless authenticated tokens cannot list appointments, but availability reads stay open (checked in authorized test).
        val roleless =
            Jwt
                .issuer("user-service")
                .subject(UUID.randomUUID().toString())
                .expiresIn(Duration.ofMinutes(5))
                .sign()
        given()
            .auth()
            .oauth2(roleless)
            .`when`()
            .get("/api/v1/appointments")
            .then()
            .statusCode(403)
    }

    @Test
    fun completionRequiresTheScheduledEndAndTerminalStatesRejectFurtherTransitions() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e184a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e184b")
        listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY").forEach {
            ensureFullDayAvailability(instructorId, it)
        }
        val start = Instant.now().plusSeconds(86400)
        val end = start.plusSeconds(3600)
        val appointmentId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(
                        """{"studentId":"$studentId","instructorId":"$instructorId",""" +
                            """"startAt":"$start","endAt":"$end","pickupLocation":"School gate"}""",
                    ).`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += appointmentId
        val instructor = token(instructorId.toString(), "INSTRUCTOR")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val student = token(studentId.toString(), "STUDENT")

        // Premature completion is a conflict and leaves the appointment confirmed.
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .post("/api/v1/appointments/$appointmentId/complete")
            .then()
            .statusCode(409)
        assertEquals("CONFIRMED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))

        // An unknown appointment is not found for an admin caller.
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .post("/api/v1/appointments/${UUID.randomUUID()}/complete")
            .then()
            .statusCode(404)

        // Once the scheduled end has passed, completion succeeds.
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery(
                    "UPDATE appointments SET start_at = now() - INTERVAL '2 hours', end_at = now() - INTERVAL '1 hour' WHERE id = ?1",
                ).setParameter(1, appointmentId)
                .executeUpdate()
        }
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .post("/api/v1/appointments/$appointmentId/complete")
            .then()
            .statusCode(204)
        assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))

        // A completed appointment is terminal: no cancel, reschedule or re-complete, and no events.
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .delete("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"startAt":"$start","endAt":"$end"}""")
            .`when`()
            .put("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .post("/api/v1/appointments/$appointmentId/complete")
            .then()
            .statusCode(409)
        assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(
            0L,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                    "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.cancelled'",
                appointmentId,
            ),
        )
        assertEquals(
            0L,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                    "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.rescheduled'",
                appointmentId,
            ),
        )
    }

    @Test
    fun concurrentCancelAndCompleteLetOnlyOneWin() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e185a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e185b")
        val appointmentId = createAppointmentAsAdmin(studentId, instructorId)

        val results = Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        pool.submit {
            ready.countDown()
            go.await()
            val status =
                given()
                    .auth()
                    .oauth2(token(studentId.toString(), "STUDENT"))
                    .`when`()
                    .delete("/api/v1/appointments/$appointmentId")
                    .then()
                    .extract()
                    .statusCode()
            results += "cancel" to status
        }
        pool.submit {
            ready.countDown()
            go.await()
            val status =
                given()
                    .auth()
                    .oauth2(token(instructorId.toString(), "INSTRUCTOR"))
                    .`when`()
                    .post("/api/v1/appointments/$appointmentId/complete")
                    .then()
                    .extract()
                    .statusCode()
            results += "complete" to status
        }
        ready.await(10, TimeUnit.SECONDS)
        go.countDown()
        pool.shutdown()
        assertEquals(true, pool.awaitTermination(30, TimeUnit.SECONDS))

        assertEquals(listOf(204, 409), results.map { it.second }.sorted())
        val winner = results.single { it.second == 204 }.first
        if (winner == "cancel") {
            assertEquals("CANCELLED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
            assertEquals(
                1L,
                count(
                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                        "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.cancelled'",
                    appointmentId,
                ),
            )
        } else {
            assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
            assertEquals(
                0L,
                count(
                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                        "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.cancelled'",
                    appointmentId,
                ),
            )
        }
    }

    @Test
    fun concurrentRescheduleAndCompleteLetOnlyOneWin() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e186a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e186b")
        listOf("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY", "SATURDAY", "SUNDAY").forEach {
            ensureFullDayAvailability(instructorId, it)
        }
        val appointmentId = createAppointmentAsAdmin(studentId, instructorId)
        val zone = ZoneId.of("America/New_York")
        val newStart =
            LocalDate
                .now(zone)
                .plusDays(2)
                .atTime(12, 0)
                .atZone(zone)
                .toInstant()
        val newEnd = newStart.plusSeconds(3600)

        val results = Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        pool.submit {
            ready.countDown()
            go.await()
            val status =
                given()
                    .auth()
                    .oauth2(token(studentId.toString(), "STUDENT"))
                    .contentType(ContentType.JSON)
                    .body("""{"startAt":"$newStart","endAt":"$newEnd"}""")
                    .`when`()
                    .put("/api/v1/appointments/$appointmentId")
                    .then()
                    .extract()
                    .statusCode()
            results += "reschedule" to status
        }
        pool.submit {
            ready.countDown()
            go.await()
            val status =
                given()
                    .auth()
                    .oauth2(token(instructorId.toString(), "INSTRUCTOR"))
                    .`when`()
                    .post("/api/v1/appointments/$appointmentId/complete")
                    .then()
                    .extract()
                    .statusCode()
            results += "complete" to status
        }
        ready.await(10, TimeUnit.SECONDS)
        go.countDown()
        pool.shutdown()
        assertEquals(true, pool.awaitTermination(30, TimeUnit.SECONDS))

        val winners = results.filter { it.second in listOf(200, 204) }
        assertEquals(1, winners.size, "expected exactly one winner, got $results")
        assertEquals(409, results.single { it.second == 409 }.second)
        if (winners.single().first == "reschedule") {
            assertEquals("RESCHEDULED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
            assertEquals(
                1L,
                count(
                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                        "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.rescheduled'",
                    appointmentId,
                ),
            )
            // The reschedule moved the end into the future, so completion is now premature.
            given()
                .auth()
                .oauth2(token(instructorId.toString(), "INSTRUCTOR"))
                .`when`()
                .post("/api/v1/appointments/$appointmentId/complete")
                .then()
                .statusCode(409)
        } else {
            assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", appointmentId))
            assertEquals(
                0L,
                count(
                    "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = " +
                        "(SELECT id::text FROM appointments WHERE id = ?1) AND event_type = 'appointment.rescheduled'",
                    appointmentId,
                ),
            )
        }
    }

    @Test
    fun authorizedCallersCanBookViewCompleteAndDefineAvailability() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e184a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e184b")
        val student = token(studentId.toString(), "STUDENT")
        val instructor = token(instructorId.toString(), "INSTRUCTOR")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        ensureFullDayAvailability(instructorId, "MONDAY")
        ensureFullDayAvailability(instructorId, "WEDNESDAY")

        val bookedId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(student)
                    .contentType(ContentType.JSON)
                    .body(bookBody(studentId, instructorId))
                    .`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += bookedId

        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-12-02T14:00:00Z","endAt":"2026-12-02T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$bookedId")
            .then()
            .statusCode(200)
        assertEquals("RESCHEDULED", storedText("SELECT status FROM appointments WHERE id = ?1", bookedId))

        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .post("/api/v1/appointments/$bookedId/complete")
            .then()
            .statusCode(204)
        assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", bookedId))

        // A completed lesson cannot be rescheduled back by the student.
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-12-05T14:00:00Z","endAt":"2026-12-05T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$bookedId")
            .then()
            .statusCode(409)
        assertEquals("COMPLETED", storedText("SELECT status FROM appointments WHERE id = ?1", bookedId))

        val secondId = createAppointmentAsAdmin(studentId, instructorId)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .post("/api/v1/appointments/$secondId/complete")
            .then()
            .statusCode(204)

        val thirdId = createAppointmentAsAdmin(studentId, instructorId)
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .delete("/api/v1/appointments/$thirdId")
            .then()
            .statusCode(204)
        assertEquals("CANCELLED", storedText("SELECT status FROM appointments WHERE id = ?1", thirdId))

        val slotId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(instructor)
                    .contentType(ContentType.JSON)
                    .body(availabilityBody(instructorId))
                    .`when`()
                    .post("/api/v1/availability")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        slotIds += slotId
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body(availabilityBody(instructorId))
            .`when`()
            .post("/api/v1/availability")
            .then()
            .statusCode(201)

        // Availability reads are open to signed-in callers, including roleless tokens.
        val roleless =
            Jwt
                .issuer("user-service")
                .subject(UUID.randomUUID().toString())
                .expiresIn(Duration.ofMinutes(5))
                .sign()
        given()
            .auth()
            .oauth2(roleless)
            .`when`()
            .get("/api/v1/availability?instructorId=$instructorId")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .get("/api/v1/availability?instructorId=$instructorId")
            .then()
            .statusCode(200)

        // Missing appointments: 404 for admins, 403 for students/instructors.
        val missing = UUID.randomUUID()
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-12-03T14:00:00Z","endAt":"2026-12-03T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$missing")
            .then()
            .statusCode(404)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-12-03T14:00:00Z","endAt":"2026-12-03T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$missing")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .post("/api/v1/appointments/$missing/complete")
            .then()
            .statusCode(403)
    }

    @Test
    fun bookingWithoutRecordedAvailabilityReturns409AndPublishingStartsOnceRecorded() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e340a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e340b")
        val body =
            """{"studentId":"$studentId","instructorId":"$instructorId",""" +
                """"startAt":"2026-11-02T14:00:00Z","endAt":"2026-11-02T15:00:00Z","pickupLocation":"School gate"}"""
        val outboxBefore = outboxCount()
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .contentType(ContentType.JSON)
            .body(body)
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(token(studentId.toString(), "STUDENT"))
            .contentType(ContentType.JSON)
            .body(body)
            .`when`()
            .post("/api/v1/appointments")
            .then()
            .statusCode(409)
        assertEquals(0, count("SELECT COUNT(*) FROM appointments WHERE instructor_id = ?1", instructorId))
        assertEquals(outboxBefore, outboxCount())

        ensureFullMondayAvailability(instructorId)
        val publishedBefore = settledPublishedEvents()
        val appointmentId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(body)
                    .`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += appointmentId
        assertEquals(1, count("SELECT COUNT(*) FROM appointments WHERE instructor_id = ?1", instructorId))
        assertPublishedDelta(publishedBefore, 1)

        val startBefore = storedText("SELECT start_at::text FROM appointments WHERE id = ?1", appointmentId)
        val endBefore = storedText("SELECT end_at::text FROM appointments WHERE id = ?1", appointmentId)
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-11-03T14:00:00Z","endAt":"2026-11-03T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(token(studentId.toString(), "STUDENT"))
            .contentType(ContentType.JSON)
            .body("""{"startAt":"2026-11-03T14:00:00Z","endAt":"2026-11-03T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/appointments/$appointmentId")
            .then()
            .statusCode(409)
        assertEquals(startBefore, storedText("SELECT start_at::text FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(endBefore, storedText("SELECT end_at::text FROM appointments WHERE id = ?1", appointmentId))
        assertEquals(
            1L,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'appointmentId' = (SELECT id::text FROM appointments WHERE id = ?1)",
                appointmentId,
            ),
        )
    }

    @Test
    fun slotEndingAtDayEndCoversBookingUntilLocalMidnight() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000e341a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e341b")
        val slotId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(
                        """{"instructorId":"$instructorId","dayOfWeek":"MONDAY",""" +
                            """"startTime":"20:00:00","endTime":"23:59:59.999999999"}""",
                    ).`when`()
                    .post("/api/v1/availability")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        slotIds += slotId

        // Mon 23:00 to Tue 00:00 in America/New_York (EST) is 04:00Z to 05:00Z.
        val appointmentId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(
                        """{"studentId":"$studentId","instructorId":"$instructorId",""" +
                            """"startAt":"2026-11-03T04:00:00Z","endAt":"2026-11-03T05:00:00Z","pickupLocation":"School gate"}""",
                    ).`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += appointmentId
    }

    @Test
    fun concurrentBookingsForTheSameInstructorLetOnlyOneWin() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e210a")
        ensureFullMondayAvailability(instructorId)
        val publishedBefore = settledPublishedEvents()
        val results = Collections.synchronizedList(mutableListOf<Pair<Int, String?>>())
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        repeat(2) {
            pool.submit {
                ready.countDown()
                go.await()
                val response =
                    given()
                        .auth()
                        .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                        .contentType(ContentType.JSON)
                        .body(
                            """{"studentId":"${UUID.randomUUID()}","instructorId":"$instructorId",""" +
                                """"startAt":"2026-11-02T14:00:00Z","endAt":"2026-11-02T15:00:00Z","pickupLocation":"School gate"}""",
                        ).`when`()
                        .post("/api/v1/appointments")
                        .then()
                        .extract()
                        .response()
                results += response.statusCode to response.path<String>("id")
            }
        }
        ready.await(10, TimeUnit.SECONDS)
        go.countDown()
        pool.shutdown()
        assertEquals(true, pool.awaitTermination(30, TimeUnit.SECONDS))

        assertEquals(listOf(201, 409), results.map { it.first }.sorted())
        results.mapNotNull { it.second }.forEach { appointmentIds += UUID.fromString(it) }
        assertEquals(1, count("SELECT COUNT(*) FROM appointments WHERE instructor_id = ?1", instructorId))
        assertPublishedDelta(publishedBefore, 1)
    }

    @Test
    fun concurrentReschedulesToTheSameSlotLetOnlyOneWin() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e211a")
        val first =
            createAppointmentAt(
                instructorId,
                "2026-11-02T14:00:00Z",
                "2026-11-02T15:00:00Z",
            )
        val second =
            createAppointmentAt(
                instructorId,
                "2026-11-02T16:00:00Z",
                "2026-11-02T17:00:00Z",
            )
        val originalRows =
            listOf(first, second).associateWith {
                storedText("SELECT a::text FROM appointments a WHERE id = ?1", it)
            }
        val results = Collections.synchronizedList(mutableListOf<Pair<UUID, Int>>())
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        listOf(first, second).forEach { id ->
            pool.submit {
                ready.countDown()
                go.await()
                results +=
                    id to
                    given()
                        .auth()
                        .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                        .contentType(ContentType.JSON)
                        .body("""{"startAt":"2026-11-02T18:00:00Z","endAt":"2026-11-02T19:00:00Z"}""")
                        .`when`()
                        .put("/api/v1/appointments/$id")
                        .then()
                        .extract()
                        .statusCode()
            }
        }
        ready.await(10, TimeUnit.SECONDS)
        go.countDown()
        pool.shutdown()
        assertEquals(true, pool.awaitTermination(30, TimeUnit.SECONDS))

        assertEquals(listOf(200, 409), results.map { it.second }.sorted())
        assertEquals(
            1,
            count(
                "SELECT COUNT(*) FROM appointments WHERE instructor_id = ?1 AND start_at = '2026-11-02T18:00:00Z'::timestamptz",
                instructorId,
            ),
        )
        val loserId = results.single { it.second == 409 }.first
        val winnerId = results.single { it.second == 200 }.first
        val rescheduledEvents =
            "SELECT COUNT(*) FROM outbox_events WHERE event_type = 'appointment.rescheduled' AND payload->>'appointmentId' = CAST(?1 AS text)"
        assertEquals(0, count(rescheduledEvents, loserId))
        assertEquals(1, count(rescheduledEvents, winnerId))
        val publishedEvent = "$rescheduledEvents AND published_at IS NOT NULL"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (count(publishedEvent, winnerId) == 0L && System.nanoTime() < deadline) {
            Thread.sleep(100)
        }
        assertEquals(1, count(publishedEvent, winnerId))
        assertEquals(originalRows[loserId], storedText("SELECT a::text FROM appointments a WHERE id = ?1", loserId))
        assertEquals(
            true,
            storedText("SELECT a::text FROM appointments a WHERE id = ?1", winnerId) != originalRows[winnerId],
        )
    }

    @Test
    fun adjacentOtherInstructorAndCancelledSlotBookingsAreAllowed() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000e212a")
        val otherInstructorId = UUID.fromString("00000000-0000-0000-0000-0000000e212b")
        val first =
            createAppointmentAt(
                instructorId,
                "2026-11-02T14:00:00Z",
                "2026-11-02T15:00:00Z",
            )

        createAppointmentAt(instructorId, "2026-11-02T15:00:00Z", "2026-11-02T16:00:00Z")
        createAppointmentAt(otherInstructorId, "2026-11-02T14:00:00Z", "2026-11-02T15:00:00Z")

        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .`when`()
            .delete("/api/v1/appointments/$first")
            .then()
            .statusCode(204)
        createAppointmentAt(instructorId, "2026-11-02T14:00:00Z", "2026-11-02T15:00:00Z")
    }

    private fun settledPublishedEvents(): Long {
        var last = AppointmentDisposableInfrastructureResource.publishedEvents()
        repeat(50) {
            Thread.sleep(100)
            val now = AppointmentDisposableInfrastructureResource.publishedEvents()
            if (now == last) return now
            last = now
        }
        return last
    }

    private fun assertPublishedDelta(
        before: Long,
        expected: Long,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            if (AppointmentDisposableInfrastructureResource.publishedEvents() - before == expected) {
                Thread.sleep(300)
                assertEquals(expected, AppointmentDisposableInfrastructureResource.publishedEvents() - before)
                return
            }
            Thread.sleep(100)
        }
        assertEquals(expected, AppointmentDisposableInfrastructureResource.publishedEvents() - before)
    }

    private fun createAppointmentAt(
        instructorId: UUID,
        startAt: String,
        endAt: String,
    ): UUID {
        ensureFullMondayAvailability(instructorId)
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(
                        """{"studentId":"${UUID.randomUUID()}","instructorId":"$instructorId",""" +
                            """"startAt":"$startAt","endAt":"$endAt","pickupLocation":"School gate"}""",
                    ).`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += id
        return id
    }

    private fun bookBody(
        studentId: UUID,
        instructorId: UUID,
    ): String {
        val start = Instant.parse("2026-11-02T14:00:00Z").plusSeconds((slotCounter++ * 3600L))
        val end = start.plusSeconds(1800)
        return """{"studentId":"$studentId","instructorId":"$instructorId",""" +
            """"startAt":"$start","endAt":"$end","pickupLocation":"School gate"}"""
    }

    private fun availabilityBody(instructorId: UUID) =
        """{"instructorId":"$instructorId","dayOfWeek":"MONDAY","startTime":"09:00:00","endTime":"12:00:00"}"""

    private fun ensureFullMondayAvailability(instructorId: UUID) = ensureFullDayAvailability(instructorId, "MONDAY")

    private fun ensureFullDayAvailability(
        instructorId: UUID,
        dayOfWeek: String,
    ) {
        val existing =
            QuarkusTransaction.requiringNew().call {
                (
                    entityManager
                        .createNativeQuery(
                            "SELECT COUNT(*) FROM instructor_availability WHERE instructor_id = ?1 AND day_of_week = ?2",
                        ).setParameter(1, instructorId)
                        .setParameter(2, dayOfWeek)
                        .singleResult as Number
                ).toLong()
            }
        if (existing > 0) return
        val slotId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(
                        """{"instructorId":"$instructorId","dayOfWeek":"$dayOfWeek",""" +
                            """"startTime":"00:00:00","endTime":"23:59:59"}""",
                    ).`when`()
                    .post("/api/v1/availability")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        slotIds += slotId
    }

    private fun createAppointmentAsAdmin(
        studentId: UUID,
        instructorId: UUID,
    ): UUID {
        ensureFullMondayAvailability(instructorId)
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(bookBody(studentId, instructorId))
                    .`when`()
                    .post("/api/v1/appointments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        appointmentIds += id
        return id
    }

    private fun tamper(jwt: String): String {
        val signatureStart = jwt.lastIndexOf('.') + 1
        val flipped = if (jwt[signatureStart] == 'A') 'B' else 'A'
        return jwt.replaceRange(signatureStart, signatureStart + 1, flipped.toString())
    }

    private fun storedText(
        sql: String,
        id: UUID,
    ): String =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery(sql)
                .setParameter(1, id)
                .singleResult
                .toString()
        }

    private fun outboxCount(): Long =
        QuarkusTransaction.requiringNew().call {
            (entityManager.createNativeQuery("SELECT COUNT(*) FROM outbox_events").singleResult as Number).toLong()
        }

    private fun count(
        sql: String,
        id: UUID,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            (entityManager.createNativeQuery(sql).setParameter(1, id).singleResult as Number).toLong()
        }

    companion object {
        private fun token(
            subject: String,
            role: String,
        ) = Jwt
            .issuer("user-service")
            .subject(subject)
            .groups(setOf(role))
            .expiresIn(Duration.ofMinutes(5))
            .sign()
    }
}
