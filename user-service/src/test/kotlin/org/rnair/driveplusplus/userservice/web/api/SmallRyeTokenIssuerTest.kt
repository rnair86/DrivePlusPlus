package org.rnair.driveplusplus.userservice.web.api

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.model.UserId
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.infrastructure.auth.SmallRyeTokenIssuer
import tools.jackson.databind.ObjectMapper
import java.util.Base64
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = JwtTestKeyResource::class, restrictToAnnotatedClass = false)
class SmallRyeTokenIssuerTest {
    @Inject
    lateinit var issuer: SmallRyeTokenIssuer

    @Test
    fun issuesSignedTokenWithIssuerSubjectGroupsAndFifteenMinuteLifetime() {
        val userId = UUID.randomUUID()

        val token = issuer.issue(UserId(userId), UserRole.INSTRUCTOR)

        val parts = token.split(".")
        assertEquals(3, parts.size)
        assertTrue(parts[2].isNotEmpty())

        val claims = ObjectMapper().readTree(Base64.getUrlDecoder().decode(parts[1]))
        assertEquals("user-service", claims["iss"].asText())
        assertEquals(userId.toString(), claims["sub"].asText())
        assertEquals(listOf("INSTRUCTOR"), claims["groups"].values().map { it.asText() })
        assertEquals(900L, claims["exp"].asLong() - claims["iat"].asLong())
    }
}
