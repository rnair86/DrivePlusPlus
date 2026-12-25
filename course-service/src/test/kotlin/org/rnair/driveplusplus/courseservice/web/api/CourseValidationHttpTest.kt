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
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CourseValidationHttpTest {
    @Inject
    lateinit var entityManager: EntityManager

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

        // No endpoint deactivates a course.
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery("UPDATE courses SET active = false WHERE id = ?1")
                .setParameter(1, UUID.fromString(id))
                .executeUpdate()
        }

        admin()
            .body(batch(id))
            .post("/api/v1/batches")
            .then()
            .statusCode(409)
            .body("type", equalTo("urn:dpp:inactive-course"))
    }
}
