package org.rnair.driveplusplus.courseservice.web.api

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.jwt.build.Jwt
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CourseValidationHttpTest {
    private val course =
        mapOf("title" to "Theory", "description" to "", "courseType" to "THEORY", "durationHours" to 1, "price" to 0)

    private fun admin() =
        given()
            .auth()
            .oauth2(
                Jwt
                    .issuer("user-service")
                    .subject(UUID.randomUUID().toString())
                    .groups(setOf("ADMIN"))
                    .expiresIn(Duration.ofMinutes(5))
                    .sign(),
            ).contentType(ContentType.JSON)

    private fun createCourse(): String =
        admin()
            .body(course)
            .post("/api/v1/courses")
            .then()
            .statusCode(201)
            .extract()
            .path("id")

    private fun batch(courseId: String) =
        mapOf(
            "courseId" to courseId,
            "instructorId" to UUID.randomUUID().toString(),
            "startDate" to "2027-03-01",
            "endDate" to "2027-03-01",
            "capacity" to 1,
        )

    @Test
    fun refusesInvalidCourseValuesOnCreateAndUpdate() {
        val id = createCourse()
        val invalid = course + ("price" to -1)

        listOf(admin().body(invalid).post("/api/v1/courses"), admin().body(invalid).put("/api/v1/courses/$id")).forEach {
            it.then().statusCode(422).body("type", equalTo("urn:dpp:invalid-course"))
        }
    }

    @Test
    fun refusesInvalidBatchValuesAndInactiveCourses() {
        val id = createCourse()

        admin()
            .body(batch(id) + ("capacity" to 0))
            .post("/api/v1/batches")
            .then()
            .statusCode(422)
            .body("type", equalTo("urn:dpp:invalid-batch"))

        setActive(id, false)

        admin()
            .body(batch(id))
            .post("/api/v1/batches")
            .then()
            .statusCode(409)
            .body("type", equalTo("urn:dpp:inactive-course"))
    }

    private fun setActive(
        courseId: String,
        active: Boolean,
    ) = admin()
        .body(mapOf("active" to active))
        .patch("/api/v1/courses/$courseId/status")
        .then()
        .statusCode(200)
        .body("active", equalTo(active))

    @Test
    fun deactivationBlocksEnrollmentUntilTheCourseIsActivatedAgain() {
        val courseId = createCourse()
        val batchId: String =
            admin()
                .body(batch(courseId))
                .post("/api/v1/batches")
                .then()
                .statusCode(201)
                .extract()
                .path("id")
        val enrollment = mapOf("studentId" to UUID.randomUUID().toString(), "batchId" to batchId)

        setActive(courseId, false)
        // Setting the current value again succeeds.
        setActive(courseId, false)
        admin()
            .body(course)
            .put("/api/v1/courses/$courseId")
            .then()
            .statusCode(200)
            .body("active", equalTo(false))
        admin()
            .body(enrollment)
            .post("/api/v1/enrollments")
            .then()
            .statusCode(409)
            .body("type", equalTo("urn:dpp:inactive-course"))

        setActive(courseId, true)
        admin()
            .body(enrollment)
            .post("/api/v1/enrollments")
            .then()
            .statusCode(201)
    }

    @Test
    fun refusesAStatusChangeWithoutAValueOrACourse() {
        val courseId = createCourse()

        // Only a JSON boolean may change the status; Jackson would otherwise read several of these as false.
        listOf(
            "",
            "null",
            "{}",
            """{"active":null}""",
            """{"active":""}""",
            """{"active":" "}""",
            """{"active":"null"}""",
            """{"active":"false"}""",
            """{"active":0}""",
        ).forEach {
            admin()
                .body(it)
                .patch("/api/v1/courses/$courseId/status")
                .then()
                .statusCode(400)
        }
        admin().get("/api/v1/courses/$courseId").then().body("active", equalTo(true))

        admin()
            .body(mapOf("active" to false))
            .patch("/api/v1/courses/${UUID.randomUUID()}/status")
            .then()
            .statusCode(404)
            .body("type", equalTo("urn:dpp:course-not-found"))
    }
}
