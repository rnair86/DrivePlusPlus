package org.rnair.driveplusplus.courseservice.web.api

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.smallrye.jwt.build.Jwt
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.courseservice.infrastructure.messaging.DisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

// Opens the /api/* path rule to show the reads stay closed if that layer is bypassed.
class PermitApiPathProfile : QuarkusTestProfile {
    override fun getConfigOverrides() = mapOf("quarkus.http.auth.permission.api.policy" to "permit")
}

@QuarkusTest
@TestProfile(PermitApiPathProfile::class)
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class CourseAnonymousReadTest {
    private val unknown = UUID.randomUUID()

    private val reads =
        mapOf(
            "/api/v1/courses" to 200,
            "/api/v1/courses/$unknown" to 404,
            "/api/v1/batches" to 200,
            "/api/v1/batches/$unknown" to 404,
            "/api/v1/batches/$unknown/sessions" to 200,
        )

    @Test
    fun anonymousReadsReturn401WithoutThePathRule() {
        reads.keys.forEach { path ->
            given()
                .`when`()
                .get(path)
                .then()
                .statusCode(401)
        }
    }

    @Test
    fun rolelessTokensStillRead() {
        val token =
            Jwt
                .issuer("user-service")
                .subject(UUID.randomUUID().toString())
                .expiresIn(Duration.ofMinutes(5))
                .sign()

        reads.forEach { (path, status) ->
            given()
                .auth()
                .oauth2(token)
                .`when`()
                .get(path)
                .then()
                .statusCode(status)
        }
    }
}
