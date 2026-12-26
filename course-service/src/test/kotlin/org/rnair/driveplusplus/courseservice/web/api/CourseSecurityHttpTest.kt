package org.rnair.driveplusplus.courseservice.web.api

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.jwt.build.Jwt
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
// Disposable schema so committed outbox rows stay invisible to the docker course-service relay polling the shared DB.
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CourseSecurityHttpTest {
    @Inject
    lateinit var entityManager: EntityManager

    private val courseIds = mutableListOf<UUID>()
    private val batchIds = mutableListOf<UUID>()
    private val sessionIds = mutableListOf<UUID>()
    private val enrollmentIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        if (courseIds.isEmpty() && batchIds.isEmpty()) return
        QuarkusTransaction.requiringNew().run {
            enrollmentIds.forEach { id ->
                entityManager
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'enrollmentId' = CAST(?1 AS text)")
                    .setParameter(1, id)
                    .executeUpdate()
            }
            batchIds.forEach { id ->
                entityManager
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'batchId' = CAST(?1 AS text)")
                    .setParameter(1, id)
                    .executeUpdate()
            }
            sessionIds.forEach { id ->
                entityManager
                    .createNativeQuery("DELETE FROM outbox_events WHERE payload->>'sessionId' = CAST(?1 AS text)")
                    .setParameter(1, id)
                    .executeUpdate()
            }
            enrollmentIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM enrollments WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
            sessionIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM class_sessions WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
            batchIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM class_batches WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
            courseIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM courses WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
        }
        courseIds.clear()
        batchIds.clear()
        sessionIds.clear()
        enrollmentIds.clear()
    }

    @Test
    fun anonymousCallsReturn401AndLeaveDataUnchanged() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d180"))
        given()
            .`when`()
            .post("/api/v1/courses")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .get("/api/v1/courses/${fixture.courseId}")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .put("/api/v1/courses/${fixture.courseId}")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .patch("/api/v1/courses/${fixture.courseId}/status")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .post("/api/v1/batches")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .get("/api/v1/batches/${fixture.batchId}/sessions")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .post("/api/v1/batches/${fixture.batchId}/sessions")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .delete("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .post("/api/v1/enrollments")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .get("/api/v1/enrollments?studentId=${fixture.studentId}")
            .then()
            .statusCode(401)
        given()
            .`when`()
            .delete("/api/v1/enrollments/${fixture.enrollmentId}")
            .then()
            .statusCode(401)

        assertEquals("Theory", storedText("SELECT title FROM courses WHERE id = ?1", fixture.courseId))
        assertEquals("PLANNED", storedText("SELECT status FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("ACTIVE", storedText("SELECT status FROM enrollments WHERE id = ?1", fixture.enrollmentId))
        assertEquals(1, count("SELECT COUNT(*) FROM enrollments WHERE batch_id = ?1", fixture.batchId))
    }

    @Test
    fun invalidTokensReturn401AndLeaveDataUnchanged() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d181"))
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
                .body(courseBody("Hacked"))
                .`when`()
                .post("/api/v1/courses")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"studentId":"${fixture.studentId}","batchId":"${fixture.batchId}"}""")
                .`when`()
                .post("/api/v1/enrollments")
                .then()
                .statusCode(401)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/courses/${fixture.courseId}")
                .then()
                .statusCode(401)
        }

        assertEquals(0, count("SELECT COUNT(*) FROM courses WHERE title = 'Hacked'"))
        assertEquals(1, count("SELECT COUNT(*) FROM enrollments WHERE batch_id = ?1", fixture.batchId))
        assertEquals("ACTIVE", storedText("SELECT status FROM enrollments WHERE id = ?1", fixture.enrollmentId))
    }

    @Test
    fun rolelessTokensKeepAuthenticatedCatalogReads() {
        // DPP-026 preserves catalog reads for authenticated callers; only mutations and enrollments are role-gated.
        val courseId = createCourse()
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
            .get("/api/v1/courses/$courseId")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(roleless)
            .`when`()
            .get("/api/v1/courses")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(roleless)
            .`when`()
            .get("/api/v1/batches")
            .then()
            .statusCode(200)
    }

    @Test
    fun forbiddenMutationsReturn403AndLeaveDataUnchanged() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d182"))
        val publishedBefore = count("SELECT COUNT(*) FROM outbox_events")
        val callers =
            listOf(
                token(fixture.studentId.toString(), "STUDENT"),
                token(fixture.instructorId.toString(), "INSTRUCTOR"),
            )
        callers.forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(courseBody("Hacked"))
                .`when`()
                .post("/api/v1/courses")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(courseBody("Hacked"))
                .`when`()
                .put("/api/v1/courses/${fixture.courseId}")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"active":false}""")
                .`when`()
                .patch("/api/v1/courses/${fixture.courseId}/status")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(batchBody(fixture.courseId, fixture.instructorId))
                .`when`()
                .post("/api/v1/batches")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"sessionDate":"2026-11-04","startTime":"09:00:00","endTime":"11:00:00","location":"Room 2"}""")
                .`when`()
                .post("/api/v1/batches/${fixture.batchId}/sessions")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"sessionDate":"2026-11-05","startTime":"09:00:00","endTime":"11:00:00"}""")
                .`when`()
                .put("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
                .then()
                .statusCode(403)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .delete("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
                .then()
                .statusCode(403)
        }

        assertEquals("Theory", storedText("SELECT title FROM courses WHERE id = ?1", fixture.courseId))
        assertEquals("true", storedText("SELECT CAST(active AS text) FROM courses WHERE id = ?1", fixture.courseId))
        assertEquals(1, count("SELECT COUNT(*) FROM class_batches WHERE course_id = ?1", fixture.courseId))
        assertEquals(1, count("SELECT COUNT(*) FROM class_sessions WHERE batch_id = ?1", fixture.batchId))
        assertEquals("PLANNED", storedText("SELECT status FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals(publishedBefore, count("SELECT COUNT(*) FROM outbox_events"))
    }

    @Test
    fun enrollmentOwnershipIsEnforcedOverHttp() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000d183a")
        val otherId = UUID.fromString("00000000-0000-0000-0000-0000000d183b")
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d183"), studentId = otherId)
        val openBatchId = createBatch(fixture.courseId, fixture.instructorId)
        val publishedBefore = count("SELECT COUNT(*) FROM outbox_events")
        val student = token(studentId.toString(), "STUDENT")
        val instructor = token(fixture.instructorId.toString(), "INSTRUCTOR")
        val enrollBody = """{"studentId":"$otherId","batchId":"${fixture.batchId}"}"""

        val owner = token(otherId.toString(), "STUDENT")
        enroll(owner, otherId, openBatchId).statusCode(403)
        given()
            .auth()
            .oauth2(owner)
            .`when`()
            .delete("/api/v1/enrollments/${fixture.enrollmentId}")
            .then()
            .statusCode(403)

        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body(enrollBody)
            .`when`()
            .post("/api/v1/enrollments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .get("/api/v1/enrollments?studentId=$otherId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .delete("/api/v1/enrollments/${fixture.enrollmentId}")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token(studentId.toString().uppercase(), "STUDENT"))
            .`when`()
            .get("/api/v1/enrollments?studentId=$studentId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .contentType(ContentType.JSON)
            .body("""{"studentId":"${fixture.instructorId}","batchId":"${fixture.batchId}"}""")
            .`when`()
            .post("/api/v1/enrollments")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .get("/api/v1/enrollments?studentId=${fixture.instructorId}")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .delete("/api/v1/enrollments/${fixture.enrollmentId}")
            .then()
            .statusCode(403)

        // A missing enrollment returns the same 403 for a student, so the response cannot reveal whether an ID exists.
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .delete("/api/v1/enrollments/${UUID.randomUUID()}")
            .then()
            .statusCode(403)

        assertEquals(1, count("SELECT COUNT(*) FROM enrollments WHERE batch_id = ?1", fixture.batchId))
        assertEquals("ACTIVE", storedText("SELECT status FROM enrollments WHERE id = ?1", fixture.enrollmentId))
        assertEquals(publishedBefore, count("SELECT COUNT(*) FROM outbox_events"))
    }

    @Test
    fun authorizedCallersCanReadAndManage() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000d184a")
        val otherId = UUID.fromString("00000000-0000-0000-0000-0000000d184b")
        val courseId = createCourse()
        val batchId = createBatch(courseId, UUID.randomUUID())
        val sessionId = createSession(batchId)
        var enrollmentId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body("""{"studentId":"$studentId","batchId":"$batchId"}""")
                    .`when`()
                    .post("/api/v1/enrollments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        enrollmentIds += enrollmentId

        val student = token(studentId.toString(), "STUDENT")
        val instructor = token(UUID.randomUUID().toString(), "INSTRUCTOR")
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        listOf(student, instructor, admin).forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/courses/$courseId")
                .then()
                .statusCode(200)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/courses")
                .then()
                .statusCode(200)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/batches?courseId=$courseId")
                .then()
                .statusCode(200)
            given()
                .auth()
                .oauth2(bearer)
                .`when`()
                .get("/api/v1/batches/$batchId/sessions")
                .then()
                .statusCode(200)
        }
        given()
            .auth()
            .oauth2(student)
            .`when`()
            .get("/api/v1/enrollments?studentId=$studentId")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/enrollments?studentId=$studentId")
            .then()
            .statusCode(200)

        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body(courseBody("Updated"))
            .`when`()
            .put("/api/v1/courses/$courseId")
            .then()
            .statusCode(200)
        assertEquals("Updated", storedText("SELECT title FROM courses WHERE id = ?1", courseId))
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"sessionDate":"2026-11-06","startTime":"13:00:00","endTime":"15:00:00"}""")
            .`when`()
            .put("/api/v1/batches/$batchId/sessions/$sessionId")
            .then()
            .statusCode(200)

        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/enrollments/$enrollmentId")
            .then()
            .statusCode(204)
        assertEquals("WITHDRAWN", storedText("SELECT status FROM enrollments WHERE id = ?1", enrollmentId))

        enrollmentId =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(admin)
                    .contentType(ContentType.JSON)
                    .body("""{"studentId":"$otherId","batchId":"$batchId"}""")
                    .`when`()
                    .post("/api/v1/enrollments")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        enrollmentIds += enrollmentId
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/enrollments/$enrollmentId")
            .then()
            .statusCode(204)
        assertEquals("WITHDRAWN", storedText("SELECT status FROM enrollments WHERE id = ?1", enrollmentId))

        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/batches/$batchId/sessions/$sessionId")
            .then()
            .statusCode(204)
        assertEquals("CANCELLED", storedText("SELECT status FROM class_sessions WHERE id = ?1", sessionId))
    }

    @Test
    fun sessionFromAnotherBatchReturns404AndLeavesSessionAndOutboxUnchanged() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d184"))
        val otherBatchId = createBatch(fixture.courseId, fixture.instructorId)
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val unknownSessionId = UUID.randomUUID()
        val rescheduleBody = """{"sessionDate":"2026-11-06","startTime":"13:00:00","endTime":"15:00:00"}"""
        val outboxBefore =
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'sessionId' = CAST(?1 AS text)",
                fixture.sessionId,
            )
        val outboxTotalBefore = count("SELECT COUNT(*) FROM outbox_events")

        val mismatchedPut =
            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body(rescheduleBody)
                .`when`()
                .put("/api/v1/batches/$otherBatchId/sessions/${fixture.sessionId}")
                .then()
                .statusCode(404)
                .extract()
                .response()
                .asString()
        val unknownPut =
            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body(rescheduleBody)
                .`when`()
                .put("/api/v1/batches/${fixture.batchId}/sessions/$unknownSessionId")
                .then()
                .statusCode(404)
                .extract()
                .response()
                .asString()
        assertEquals(
            unknownPut.replace(unknownSessionId.toString(), "<id>"),
            mismatchedPut.replace(fixture.sessionId.toString(), "<id>"),
        )

        val mismatchedDelete =
            given()
                .auth()
                .oauth2(admin)
                .`when`()
                .delete("/api/v1/batches/$otherBatchId/sessions/${fixture.sessionId}")
                .then()
                .statusCode(404)
                .extract()
                .response()
                .asString()
        val unknownDelete =
            given()
                .auth()
                .oauth2(admin)
                .`when`()
                .delete("/api/v1/batches/${fixture.batchId}/sessions/$unknownSessionId")
                .then()
                .statusCode(404)
                .extract()
                .response()
                .asString()
        assertEquals(
            unknownDelete.replace(unknownSessionId.toString(), "<id>"),
            mismatchedDelete.replace(fixture.sessionId.toString(), "<id>"),
        )

        assertEquals("PLANNED", storedText("SELECT status FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("2026-11-03", storedText("SELECT session_date::text FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("09:00:00", storedText("SELECT start_time::text FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("11:00:00", storedText("SELECT end_time::text FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("Room 1", storedText("SELECT location FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals(fixture.batchId.toString(), storedText("SELECT batch_id::text FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals(
            outboxBefore,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'sessionId' = CAST(?1 AS text)",
                fixture.sessionId,
            ),
        )
        assertEquals(
            0,
            count(
                "SELECT COUNT(*) FROM outbox_events " +
                    "WHERE payload->>'sessionId' = CAST(?1 AS text) " +
                    "AND event_type IN ('class.session.rescheduled', 'class.session.cancelled')",
                fixture.sessionId,
            ),
        )
        assertEquals(
            0,
            count(
                "SELECT COUNT(*) FROM outbox_events " +
                    "WHERE payload->>'sessionId' = CAST(?1 AS text) " +
                    "AND event_type IN ('class.session.rescheduled', 'class.session.cancelled')",
                unknownSessionId,
            ),
        )
        assertEquals(outboxTotalBefore, count("SELECT COUNT(*) FROM outbox_events"))
    }

    @Test
    fun invalidSessionDatesTimesAndStateChangesReturn422Or409AndLeaveSessionUnchanged() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d185"))
        val admin = token(UUID.randomUUID().toString(), "ADMIN")

        listOf(
            """{"sessionDate":"2026-11-01","startTime":"09:00:00","endTime":"11:00:00"}""",
            """{"sessionDate":"2026-12-12","startTime":"09:00:00","endTime":"11:00:00"}""",
            """{"sessionDate":"2026-11-03","startTime":"09:00:00","endTime":"09:00:00"}""",
            """{"sessionDate":"2026-11-03","startTime":"11:00:00","endTime":"09:00:00"}""",
        ).forEach { body ->
            given()
                .auth()
                .oauth2(admin)
                .contentType(ContentType.JSON)
                .body(body)
                .`when`()
                .post("/api/v1/batches/${fixture.batchId}/sessions")
                .then()
                .statusCode(422)
        }
        listOf("2026-11-02", "2026-12-11").forEach { date ->
            val created =
                UUID.fromString(
                    given()
                        .auth()
                        .oauth2(admin)
                        .contentType(ContentType.JSON)
                        .body("""{"sessionDate":"$date","startTime":"09:00:00","endTime":"11:00:00"}""")
                        .`when`()
                        .post("/api/v1/batches/${fixture.batchId}/sessions")
                        .then()
                        .statusCode(201)
                        .extract()
                        .path<String>("id"),
                )
            sessionIds += created
        }
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"sessionDate":"2026-12-12","startTime":"09:00:00","endTime":"11:00:00"}""")
            .`when`()
            .put("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(422)
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"sessionDate":"2026-11-06","startTime":"13:00:00","endTime":"13:00:00"}""")
            .`when`()
            .put("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(422)
        assertEquals("PLANNED", storedText("SELECT status FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("2026-11-03", storedText("SELECT session_date::text FROM class_sessions WHERE id = ?1", fixture.sessionId))

        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"sessionDate":"2026-11-06","startTime":"13:00:00","endTime":"15:00:00"}""")
            .`when`()
            .put("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(200)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(204)
        given()
            .auth()
            .oauth2(admin)
            .contentType(ContentType.JSON)
            .body("""{"sessionDate":"2026-11-07","startTime":"13:00:00","endTime":"15:00:00"}""")
            .`when`()
            .put("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/batches/${fixture.batchId}/sessions/${fixture.sessionId}")
            .then()
            .statusCode(409)

        assertEquals("CANCELLED", storedText("SELECT status FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals("2026-11-06", storedText("SELECT session_date::text FROM class_sessions WHERE id = ?1", fixture.sessionId))
        assertEquals(
            1,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'sessionId' = CAST(?1 AS text) AND event_type='class.session.rescheduled'",
                fixture.sessionId,
            ),
        )
        assertEquals(
            1,
            count(
                "SELECT COUNT(*) FROM outbox_events WHERE payload->>'sessionId' = CAST(?1 AS text) AND event_type='class.session.cancelled'",
                fixture.sessionId,
            ),
        )
        assertEquals(
            2,
            count("SELECT COUNT(*) FROM class_sessions WHERE batch_id = ?1 AND status = 'PLANNED'", fixture.batchId),
        )
    }

    @Test
    fun rejectedEnrollmentsReturnTheirProblemType() {
        val fixture = Fixture(UUID.fromString("00000000-0000-0000-0000-00000000d186"))
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val fullBatchId = createBatch(fixture.courseId, fixture.instructorId, capacity = 1)
        enroll(admin, UUID.randomUUID(), fullBatchId).statusCode(201).let { enrollmentIds += UUID.fromString(it.extract().path("id")) }

        enroll(admin, UUID.randomUUID(), fullBatchId).statusCode(409).body("type", equalTo("urn:dpp:batch-full"))
        enroll(admin, fixture.studentId, fixture.batchId).statusCode(409).body("type", equalTo("urn:dpp:already-enrolled"))

        execute("UPDATE class_batches SET status = 'CANCELLED' WHERE id = ?1", fullBatchId)
        enroll(admin, UUID.randomUUID(), fullBatchId).statusCode(409).body("type", equalTo("urn:dpp:batch-not-scheduled"))
        execute("UPDATE courses SET active = false WHERE id = ?1", fixture.courseId)
        enroll(admin, UUID.randomUUID(), fixture.batchId).statusCode(409).body("type", equalTo("urn:dpp:inactive-course"))
    }

    @Test
    fun batchListReportsSeatsLeftFromActiveEnrollmentsOnly() {
        val admin = token(UUID.randomUUID().toString(), "ADMIN")
        val courseId = createCourse()
        val batchId = createBatch(courseId, UUID.randomUUID(), capacity = 10)
        val emptyBatchId = createBatch(courseId, UUID.randomUUID(), capacity = 5)
        val otherBatchId = createBatch(courseId, UUID.randomUUID(), capacity = 6)
        val otherIds =
            List(2) {
                UUID.fromString(enroll(admin, UUID.randomUUID(), otherBatchId).statusCode(201).extract().path<String>("id"))
            }
        enrollmentIds += otherIds
        execute("UPDATE enrollments SET status = 'COMPLETED' WHERE id = ?1", otherIds.first())
        val ids =
            List(4) {
                UUID.fromString(enroll(admin, UUID.randomUUID(), batchId).statusCode(201).extract().path<String>("id"))
            }
        enrollmentIds += ids
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .delete("/api/v1/enrollments/${ids.first()}")
            .then()
            .statusCode(204)

        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/batches?courseId=$courseId")
            .then()
            .statusCode(200)
            .body("items.find { it.id == '$batchId' }.seatsLeft", equalTo(7))
            .body("items.find { it.id == '$emptyBatchId' }.seatsLeft", equalTo(5))
            .body("items.find { it.id == '$otherBatchId' }.seatsLeft", equalTo(5))
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/batches/$batchId")
            .then()
            .statusCode(200)
            .body("seatsLeft", equalTo(7))
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "STUDENT"))
            .`when`()
            .get("/api/v1/batches/${UUID.randomUUID()}")
            .then()
            .statusCode(404)
            .body("type", equalTo("urn:dpp:batch-not-found"))
        given()
            .auth()
            .oauth2(admin)
            .`when`()
            .get("/api/v1/batches?courseId=${UUID.randomUUID()}")
            .then()
            .statusCode(200)
            .body("totalElements", equalTo(0))
    }

    private fun enroll(
        bearer: String,
        studentId: UUID,
        batchId: UUID,
    ) = given()
        .auth()
        .oauth2(bearer)
        .contentType(ContentType.JSON)
        .body("""{"studentId":"$studentId","batchId":"$batchId"}""")
        .`when`()
        .post("/api/v1/enrollments")
        .then()

    private inner class Fixture(
        seed: UUID,
        val studentId: UUID = UUID.fromString("00000000-0000-0000-0000-${seed.toString().takeLast(12)}"),
    ) {
        val instructorId: UUID = UUID.fromString("00000000-0000-0000-0000-${seed.toString().takeLast(11)}1")
        val courseId: UUID
        val batchId: UUID
        var sessionId: UUID
        var enrollmentId: UUID

        init {
            courseId = createCourse()
            batchId = createBatch(courseId, instructorId)
            sessionId = createSession(batchId)
            enrollmentId =
                UUID.fromString(
                    given()
                        .auth()
                        .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                        .contentType(ContentType.JSON)
                        .body("""{"studentId":"$studentId","batchId":"$batchId"}""")
                        .`when`()
                        .post("/api/v1/enrollments")
                        .then()
                        .statusCode(201)
                        .extract()
                        .path<String>("id"),
                )
            enrollmentIds += enrollmentId
        }
    }

    private fun createCourse(): UUID {
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(courseBody("Theory"))
                    .`when`()
                    .post("/api/v1/courses")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        courseIds += id
        return id
    }

    private fun createBatch(
        courseId: UUID,
        instructorId: UUID,
        capacity: Int = 8,
    ): UUID {
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(batchBody(courseId, instructorId, capacity))
                    .`when`()
                    .post("/api/v1/batches")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        batchIds += id
        return id
    }

    private fun createSession(batchId: UUID): UUID {
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body("""{"sessionDate":"2026-11-03","startTime":"09:00:00","endTime":"11:00:00","location":"Room 1"}""")
                    .`when`()
                    .post("/api/v1/batches/$batchId/sessions")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        sessionIds += id
        return id
    }

    private fun courseBody(title: String) =
        """{"title":"$title","description":"Classroom theory","courseType":"THEORY","durationHours":12,"price":150.00}"""

    private fun batchBody(
        courseId: UUID,
        instructorId: UUID,
        capacity: Int = 8,
    ) = """{"courseId":"$courseId","instructorId":"$instructorId","startDate":"2026-11-02","endDate":"2026-12-11","capacity":$capacity}"""

    private fun tamper(jwt: String): String {
        val signatureStart = jwt.lastIndexOf('.') + 1
        val flipped = if (jwt[signatureStart] == 'A') 'B' else 'A'
        return jwt.replaceRange(signatureStart, signatureStart + 1, flipped.toString())
    }

    private fun execute(
        sql: String,
        id: UUID,
    ) = QuarkusTransaction.requiringNew().run {
        entityManager.createNativeQuery(sql).setParameter(1, id).executeUpdate()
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

    private fun count(
        sql: String,
        id: UUID? = null,
    ): Long =
        QuarkusTransaction.requiringNew().call {
            val query = entityManager.createNativeQuery(sql)
            if (id != null) query.setParameter(1, id)
            (query.singleResult as Number).toLong()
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
