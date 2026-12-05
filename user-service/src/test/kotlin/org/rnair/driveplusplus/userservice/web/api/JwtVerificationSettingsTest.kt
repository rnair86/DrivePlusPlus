package org.rnair.driveplusplus.userservice.web.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/**
 * Every service verifies the token issued here, so each one must carry the same expiration grace.
 * SmallRye ignores 0 and falls back to 60 seconds, so 1 is the smallest value that takes effect.
 */
class JwtVerificationSettingsTest {
    private val services =
        listOf(
            "appointment-service",
            "course-service",
            "notification-preference-service",
            "notification-service",
            "payment-service",
            "test-service",
            "user-service",
        )

    @Test
    fun everyServiceSetsTheSameJwtExpirationGrace() {
        val repoRoot = findRepoRoot()

        services.forEach { service ->
            val file = repoRoot.resolve("$service/src/main/resources/application.properties")
            val properties = Properties().apply { Files.newBufferedReader(file).use(::load) }

            assertEquals("1", properties.getProperty("mp.jwt.verify.clock.skew"), service)
        }
    }

    private fun findRepoRoot(): Path =
        generateSequence(Path.of("").toAbsolutePath()) { it.parent }
            .firstOrNull { dir ->
                Files.exists(dir.resolve("settings.gradle.kts")) &&
                    services.all { service -> Files.isDirectory(dir.resolve(service)) }
            }
            ?: error("Could not locate repository root containing settings.gradle.kts and all service directories")
}
