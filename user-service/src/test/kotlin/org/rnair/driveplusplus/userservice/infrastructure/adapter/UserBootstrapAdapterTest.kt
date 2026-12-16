package org.rnair.driveplusplus.userservice.infrastructure.adapter

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.quarkus.runtime.StartupEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.util.Optional
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

class UserBootstrapAdapterTest {
    private val repository = mockk<UserAccountRepository>()
    private val hasher = mockk<PasswordHasher>()
    private val logged = mutableListOf<Pair<java.util.logging.Level, String>>()
    private val logHandler =
        object : Handler() {
            override fun publish(record: LogRecord) {
                logged += record.level to record.message.orEmpty()
            }

            override fun flush() = Unit

            override fun close() = Unit
        }

    @BeforeEach
    fun captureLogs() {
        every { repository.acquireBootstrapLock() } just runs
        Logger.getLogger("").addHandler(logHandler)
    }

    @AfterEach
    fun releaseLogs() {
        Logger.getLogger("").removeHandler(logHandler)
    }

    private fun adapter(
        email: String?,
        password: String?,
    ) = UserBootstrapAdapter(repository, hasher, Optional.ofNullable(email), Optional.ofNullable(password))

    @Test
    fun createdOutcomeLogsCreationWithoutSecrets() {
        every { repository.getCount() } returns 0L
        every { hasher.hash(any()) } returns "hash"
        every { repository.save(any()) } answers { firstArg() }

        adapter("first@example.com", "s3cret").onStart(StartupEvent())

        assertEquals(listOf(java.util.logging.Level.INFO to "Bootstrap admin created"), logged)
        assertFalse(logged.any { (_, message) -> "s3cret" in message || "first@example.com" in message })
    }

    @Test
    fun missingCredentialsOutcomeLogsWarningWithoutSecrets() {
        every { repository.getCount() } returns 0L

        adapter("first@example.com", null).onStart(StartupEvent())

        assertEquals(
            listOf(
                java.util.logging.Level.WARNING to
                    "No admin created: set dpp.bootstrap.admin.email and dpp.bootstrap.admin.password " +
                    "(DPP_BOOTSTRAP_ADMIN_EMAIL, DPP_BOOTSTRAP_ADMIN_PASSWORD) to provision the first admin",
            ),
            logged,
        )
        assertFalse(logged.any { (_, message) -> "first@example.com" in message })
    }

    @Test
    fun alreadyProvisionedOutcomeLogsNothing() {
        every { repository.getCount() } returns 1L

        adapter("first@example.com", "s3cret").onStart(StartupEvent())

        assertTrue(logged.isEmpty(), "expected no bootstrap log when accounts already exist")
    }
}
