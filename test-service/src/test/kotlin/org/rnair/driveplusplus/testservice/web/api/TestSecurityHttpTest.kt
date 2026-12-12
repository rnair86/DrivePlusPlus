package org.rnair.driveplusplus.testservice.web.api

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.jwt.build.Jwt
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.testservice.infrastructure.messaging.TestDisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = TestDisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class TestSecurityHttpTest {
    @Inject
    lateinit var entityManager: EntityManager

    private val testIds = mutableListOf<UUID>()

    @AfterEach
    fun cleanup() {
        if (testIds.isEmpty()) return
        QuarkusTransaction.requiringNew().run {
            testIds.forEach { id ->
                entityManager.createNativeQuery("DELETE FROM test_schedules WHERE id = ?1").setParameter(1, id).executeUpdate()
            }
        }
        testIds.clear()
    }

    @Test
    fun anonymousAndInvalidTokensReturn401AndLeaveTheScheduleUnchanged() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b301")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000b302")
        val before = TestDisposableInfrastructureResource.publishedEvents()
        val testId = scheduleAsAdmin(studentId, examinerId)
        val events = awaitEvents(before + 1)
        val queued = outboxCount()
        val bearers = listOf(null, "not.a.jwt", tamper(token(UUID.randomUUID().toString(), "ADMIN")))

        bearers.forEach { bearer ->
            val schedule = given().contentType(ContentType.JSON).body(scheduleBody(studentId, examinerId))
            val list = given()
            val change = given().contentType(ContentType.JSON).body("""{"scheduledAt":"2026-12-01T15:00:00Z"}""")
            val result = given().contentType(ContentType.JSON).body("""{"result":"PASS","notes":"no"}""")
            if (bearer != null) {
                schedule.auth().oauth2(bearer)
                list.auth().oauth2(bearer)
                change.auth().oauth2(bearer)
                result.auth().oauth2(bearer)
            }
            schedule
                .`when`()
                .post("/api/v1/tests")
                .then()
                .statusCode(401)
            list
                .`when`()
                .get("/api/v1/tests?studentId=$studentId")
                .then()
                .statusCode(401)
            change
                .`when`()
                .put("/api/v1/tests/$testId")
                .then()
                .statusCode(401)
            val delete = given()
            if (bearer != null) delete.auth().oauth2(bearer)
            delete
                .`when`()
                .delete("/api/v1/tests/$testId")
                .then()
                .statusCode(401)
            result
                .`when`()
                .post("/api/v1/tests/$testId/result")
                .then()
                .statusCode(401)
        }

        assertEquals("SCHEDULED", stored("SELECT status FROM test_schedules WHERE id = ?1", testId))
        assertEquals("", stored("SELECT COALESCE(result, '') FROM test_schedules WHERE id = ?1", testId))
        assertEquals(events, TestDisposableInfrastructureResource.publishedEvents())
        assertEquals(queued, outboxCount())
    }

    @Test
    fun forbiddenCallsReturn403AndDoNotChangeTheScheduleOrEmitEvents() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b311")
        val otherStudentId = UUID.fromString("00000000-0000-0000-0000-00000000b312")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000b313")
        val otherExaminerId = UUID.fromString("00000000-0000-0000-0000-00000000b314")
        val before = TestDisposableInfrastructureResource.publishedEvents()
        val testId = scheduleAsAdmin(studentId, examinerId)
        val unassignedId = scheduleAsAdmin(studentId, null)
        val events = awaitEvents(before + 2)
        val queued = outboxCount()
        val student = token(studentId.toString(), "STUDENT")
        val otherStudent = token(otherStudentId.toString(), "STUDENT")
        val examiner = token(examinerId.toString(), "INSTRUCTOR")
        val otherExaminer = token(otherExaminerId.toString(), "INSTRUCTOR")
        val upperExaminer = token(examinerId.toString().uppercase(), "INSTRUCTOR")

        listOf(student, examiner).forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body(scheduleBody(studentId, examinerId))
                .`when`()
                .post("/api/v1/tests")
                .then()
                .statusCode(403)
        }
        given()
            .auth()
            .oauth2(otherStudent)
            .`when`()
            .get("/api/v1/tests?studentId=$studentId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token(studentId.toString().uppercase(), "STUDENT"))
            .`when`()
            .get("/api/v1/tests?studentId=$studentId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("""{"scheduledAt":"2026-12-02T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/tests/$testId")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(examiner)
            .`when`()
            .delete("/api/v1/tests/$testId")
            .then()
            .statusCode(403)
        listOf(student, otherExaminer, upperExaminer).forEach { bearer ->
            given()
                .auth()
                .oauth2(bearer)
                .contentType(ContentType.JSON)
                .body("""{"result":"FAIL","notes":"denied"}""")
                .`when`()
                .post("/api/v1/tests/$testId/result")
                .then()
                .statusCode(403)
        }
        given()
            .auth()
            .oauth2(examiner)
            .contentType(ContentType.JSON)
            .body("""{"result":"PASS","notes":"unassigned"}""")
            .`when`()
            .post("/api/v1/tests/$unassignedId/result")
            .then()
            .statusCode(403)

        assertEquals("SCHEDULED", stored("SELECT status FROM test_schedules WHERE id = ?1", testId))
        assertEquals("SCHEDULED", stored("SELECT status FROM test_schedules WHERE id = ?1", unassignedId))
        assertEquals("", stored("SELECT COALESCE(result, '') FROM test_schedules WHERE id = ?1", testId))
        assertEquals("", stored("SELECT COALESCE(result, '') FROM test_schedules WHERE id = ?1", unassignedId))
        val scheduledAtUtc = "SELECT to_char(scheduled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS') FROM test_schedules WHERE id = ?1"
        assertEquals("2026-11-20 15:00:00", stored(scheduledAtUtc, testId))
        assertEquals("2026-11-20 15:00:00", stored(scheduledAtUtc, unassignedId))
        assertEquals(events, TestDisposableInfrastructureResource.publishedEvents())
        assertEquals(queued, outboxCount())
        assertEquals(2L, count("SELECT COUNT(*) FROM test_schedules WHERE student_id = ?1", studentId))
    }

    @Test
    fun disallowedRolesAreRejectedBeforeParameterBinding() {
        val student = token(UUID.randomUUID().toString(), "STUDENT")
        val instructor = token(UUID.randomUUID().toString(), "INSTRUCTOR")
        val before = TestDisposableInfrastructureResource.publishedEvents()
        val queued = outboxCount()

        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .get("/api/v1/tests")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("{")
            .`when`()
            .post("/api/v1/tests")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(instructor)
            .`when`()
            .delete("/api/v1/tests/not-a-uuid")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(student)
            .contentType(ContentType.JSON)
            .body("{")
            .`when`()
            .post("/api/v1/tests/not-a-uuid/result")
            .then()
            .statusCode(403)

        assertEquals(before, TestDisposableInfrastructureResource.publishedEvents())
        assertEquals(queued, outboxCount())
    }

    @Test
    fun authorizedCallersCanListAndRecordAndACompletedTestCannotBeRescheduled() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b321")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000b322")
        val before = TestDisposableInfrastructureResource.publishedEvents()
        val testId = scheduleAsAdmin(studentId, examinerId)
        val unassignedId = scheduleAsAdmin(studentId, null)

        given()
            .auth()
            .oauth2(token(studentId.toString(), "STUDENT"))
            .`when`()
            .get("/api/v1/tests?studentId=$studentId")
            .then()
            .statusCode(200)
            .body("id", hasItems(testId.toString(), unassignedId.toString()))
        given()
            .auth()
            .oauth2(token(examinerId.toString(), "INSTRUCTOR"))
            .contentType(ContentType.JSON)
            .body("""{"result":"PASS","notes":"Clean run"}""")
            .`when`()
            .post("/api/v1/tests/$testId/result")
            .then()
            .statusCode(204)
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .contentType(ContentType.JSON)
            .body("""{"scheduledAt":"2026-12-03T15:00:00Z"}""")
            .`when`()
            .put("/api/v1/tests/$testId")
            .then()
            .statusCode(409)
        given()
            .auth()
            .oauth2(token(examinerId.toString(), "STUDENT"))
            .contentType(ContentType.JSON)
            .body("""{"result":"FAIL","notes":"same subject"}""")
            .`when`()
            .post("/api/v1/tests/$unassignedId/result")
            .then()
            .statusCode(403)
        given()
            .auth()
            .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
            .contentType(ContentType.JSON)
            .body("""{"result":"FAIL","notes":"unassigned"}""")
            .`when`()
            .post("/api/v1/tests/$unassignedId/result")
            .then()
            .statusCode(204)

        val scheduledAtUtc = "SELECT to_char(scheduled_at AT TIME ZONE 'UTC', 'YYYY-MM-DD HH24:MI:SS') FROM test_schedules WHERE id = ?1"
        assertEquals("COMPLETED", stored("SELECT status FROM test_schedules WHERE id = ?1", testId))
        assertEquals("PASS", stored("SELECT result FROM test_schedules WHERE id = ?1", testId))
        assertEquals("2026-11-20 15:00:00", stored(scheduledAtUtc, testId))
        assertEquals("COMPLETED", stored("SELECT status FROM test_schedules WHERE id = ?1", unassignedId))
        assertEquals("FAIL", stored("SELECT result FROM test_schedules WHERE id = ?1", unassignedId))
        assertEquals(before + 4, awaitEvents(before + 4))
    }

    private fun scheduleAsAdmin(
        studentId: UUID,
        examinerId: UUID?,
    ): UUID {
        val id =
            UUID.fromString(
                given()
                    .auth()
                    .oauth2(token(UUID.randomUUID().toString(), "ADMIN"))
                    .contentType(ContentType.JSON)
                    .body(scheduleBody(studentId, examinerId))
                    .`when`()
                    .post("/api/v1/tests")
                    .then()
                    .statusCode(201)
                    .extract()
                    .path<String>("id"),
            )
        testIds += id
        return id
    }

    private fun scheduleBody(
        studentId: UUID,
        examinerId: UUID?,
    ): String {
        val examiner = examinerId?.let { "\"$it\"" } ?: "null"
        return """
            {"studentId":"$studentId","testType":"MOCK_THEORY","scheduledAt":"2026-11-20T15:00:00Z","location":"Room 2","examinerOrInstructorId":$examiner}
            """.trimIndent()
    }

    private fun awaitEvents(expected: Long): Long {
        val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        var count = TestDisposableInfrastructureResource.publishedEvents()
        while (count < expected && System.nanoTime() < deadline) {
            Thread.sleep(100)
            count = TestDisposableInfrastructureResource.publishedEvents()
        }
        assertEquals(expected, count)
        return count
    }

    private fun stored(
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

    private fun tamper(jwt: String): String {
        val signatureStart = jwt.lastIndexOf('.') + 1
        val flipped = if (jwt[signatureStart] == 'A') 'B' else 'A'
        return jwt.replaceRange(signatureStart, signatureStart + 1, flipped.toString())
    }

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
