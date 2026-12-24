package org.rnair.driveplusplus.courseservice.web.api

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.restassured.RestAssured.given
import io.smallrye.jwt.build.Jwt
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CoursePageLimitHttpTest {
    private val lists = listOf("/api/v1/courses", "/api/v1/batches")

    private fun get(path: String) =
        given()
            .auth()
            .oauth2(
                Jwt
                    .issuer("user-service")
                    .subject(UUID.randomUUID().toString())
                    .groups(setOf("ADMIN"))
                    .expiresIn(Duration.ofMinutes(5))
                    .sign(),
            ).`when`()
            .get(path)
            .then()

    @Test
    fun listsAcceptTheDefaultsAndTheLargestSize() {
        lists.forEach { path ->
            get(path).statusCode(200).body("page", equalTo(0)).body("size", equalTo(20))
            get("$path?size=100").statusCode(200).body("size", equalTo(100))
        }
    }

    @Test
    fun listsRejectOutOfRangeValues() {
        lists.forEach { path ->
            listOf("size=101", "size=0", "page=-1").forEach { query ->
                get("$path?$query").statusCode(422).body("type", equalTo("urn:dpp:invalid-page-request"))
            }
        }
    }
}
