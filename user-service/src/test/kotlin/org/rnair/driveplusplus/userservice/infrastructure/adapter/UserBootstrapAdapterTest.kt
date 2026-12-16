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
    private val logged = mutableListOf<String>()
    private val logHandler =
        object : Handler() {
            override fun publish(record: LogRecord) {
                logged += record.message.orEmpty()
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

        assertEquals(listOf("Bootstrap admin created"), logged)
        assertFalse(logged.any { "s3cret" in it || "first@example.com" in it })
    }

    @Test
    fun missingCredentialsOutcomeLogsWarningWithoutSecrets() {
        every { repository.getCount() } returns 0L

        adapter("first@example.com", null).onStart(StartupEvent())

        assertEquals(1, logged.size)
        assertTrue(logged.single().startsWith("No admin created: set dpp.bootstrap.admin.email"))
        assertFalse(logged.any { "first@example.com" in it })
    }

    @Test
    fun alreadyProvisionedOutcomeLogsNothing() {
        every { repository.getCount() } returns 1L

        adapter("first@example.com", "s3cret").onStart(StartupEvent())

        assertTrue(logged.isEmpty(), "expected no bootstrap log when accounts already exist")
    }
}
