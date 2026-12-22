package org.rnair.driveplusplus.appointmentservice.web.api

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.restassured.RestAssured.given
import io.smallrye.jwt.build.Jwt
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.appointmentservice.infrastructure.messaging.AppointmentDisposableInfrastructureResource
import java.time.Duration
import java.util.UUID

// Opens the /api/* path rule to show the read stays closed if that layer is bypassed.
class PermitApiPathProfile : QuarkusTestProfile {
    override fun getConfigOverrides() = mapOf("quarkus.http.auth.permission.api.policy" to "permit")
}

@QuarkusTest
@TestProfile(PermitApiPathProfile::class)
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = true)
@QuarkusTestResource(value = AppointmentDisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class AvailabilityAnonymousReadTest {
    private val path = "/api/v1/availability?instructorId=${UUID.randomUUID()}"

    @Test
    fun anonymousReadReturns401WithoutThePathRule() {
        given()
            .`when`()
            .get(path)
            .then()
            .statusCode(401)
    }

    @Test
    fun rolelessTokensStillRead() {
        val token =
            Jwt
                .issuer("user-service")
                .subject(UUID.randomUUID().toString())
                .expiresIn(Duration.ofMinutes(5))
                .sign()

        given()
            .auth()
            .oauth2(token)
            .`when`()
            .get(path)
            .then()
            .statusCode(200)
    }
}
