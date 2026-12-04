package org.rnair.driveplusplus.userservice.application.services

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import io.quarkus.runtime.StartupEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.util.Optional
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger

class UserBootstrapServiceTest {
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

    private fun service(
        email: String?,
        password: String?,
    ) = UserBootstrapService(repository, hasher, Optional.ofNullable(email), Optional.ofNullable(password))

    @Test
    fun createsOneActiveAdminWithHashedPasswordWhenTableIsEmptyAndBothSettingsAreSet() {
        val saved = slot<UserAccount>()
        every { repository.getCount() } returns 0L
        every { hasher.hash("s3cret") } returns "hashed-s3cret"
        every { repository.save(capture(saved)) } answers { saved.captured }

        service("first@example.com", "s3cret").onStart(StartupEvent())

        verify(exactly = 1) { repository.save(any()) }
        assertEquals("first@example.com", saved.captured.email)
        assertEquals("hashed-s3cret", saved.captured.passwordHash)
        assertEquals(UserRole.ADMIN, saved.captured.role)
        assertEquals(AccountStatus.ACTIVE, saved.captured.status)
    }

    @Test
    fun createsNoAdminWhenEmailIsMissing() {
        every { repository.getCount() } returns 0L

        service(null, "s3cret").onStart(StartupEvent())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun createsNoAdminWhenPasswordIsMissing() {
        every { repository.getCount() } returns 0L

        service("first@example.com", null).onStart(StartupEvent())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun treatsBlankSettingsAsMissing() {
        every { repository.getCount() } returns 0L

        service("  ", "").onStart(StartupEvent())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun leavesPopulatedDatabaseUntouchedEvenWhenCredentialsAreSupplied() {
        every { repository.getCount() } returns 3L

        service("first@example.com", "s3cret").onStart(StartupEvent())

        verify(exactly = 0) { repository.save(any()) }
        verify(exactly = 0) { hasher.hash(any()) }
    }

    @Test
    fun takesBootstrapLockBeforeCountingAccounts() {
        every { repository.getCount() } returns 1L

        service("first@example.com", "s3cret").onStart(StartupEvent())

        verifyOrder {
            repository.acquireBootstrapLock()
            repository.getCount()
        }
    }

    @Test
    fun neverLogsTheEmailOrPassword() {
        val saved = slot<UserAccount>()
        every { repository.getCount() } returns 0L
        every { hasher.hash(any()) } returns "hash"
        every { repository.save(capture(saved)) } answers { saved.captured }

        service("first@example.com", "s3cret").onStart(StartupEvent())
        service("first@example.com", null).onStart(StartupEvent())

        assertTrue(logged.isNotEmpty(), "expected the bootstrap to log something")
        assertFalse(logged.any { "s3cret" in it || "first@example.com" in it })
    }
}
