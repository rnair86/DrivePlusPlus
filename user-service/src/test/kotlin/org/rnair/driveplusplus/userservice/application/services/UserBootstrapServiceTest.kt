package org.rnair.driveplusplus.userservice.application.services

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.userservice.core.exceptions.MAX_PASSWORD_LENGTH
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.UserAccount
import org.rnair.driveplusplus.userservice.core.model.UserRole
import org.rnair.driveplusplus.userservice.core.repository.PasswordHasher
import org.rnair.driveplusplus.userservice.core.repository.UserAccountRepository
import java.util.Optional

class UserBootstrapServiceTest {
    private val repository = mockk<UserAccountRepository>()
    private val hasher = mockk<PasswordHasher>()

    @BeforeEach
    fun stubLock() {
        every { repository.acquireBootstrapLock() } just runs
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

        assertEquals(BootstrapOutcome.CREATED, service("first@example.com", "s3cret").execute())

        verify(exactly = 1) { repository.save(any()) }
        assertEquals("first@example.com", saved.captured.email)
        assertEquals("hashed-s3cret", saved.captured.passwordHash)
        assertEquals(UserRole.ADMIN, saved.captured.role)
        assertEquals(AccountStatus.ACTIVE, saved.captured.status)
    }

    @Test
    fun createsNoAdminWhenEmailIsMissing() {
        every { repository.getCount() } returns 0L

        assertEquals(BootstrapOutcome.MISSING_CREDENTIALS, service(null, "s3cret").execute())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun createsNoAdminWhenPasswordIsMissing() {
        every { repository.getCount() } returns 0L

        assertEquals(BootstrapOutcome.MISSING_CREDENTIALS, service("first@example.com", null).execute())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun treatsBlankSettingsAsMissing() {
        every { repository.getCount() } returns 0L

        assertEquals(BootstrapOutcome.MISSING_CREDENTIALS, service("  ", "").execute())

        verify(exactly = 0) { repository.save(any()) }
    }

    @Test
    fun createsNoAdminWhenPasswordExceedsMaxLength() {
        every { repository.getCount() } returns 0L

        assertEquals(
            BootstrapOutcome.MISSING_CREDENTIALS,
            service("first@example.com", "p".repeat(MAX_PASSWORD_LENGTH + 1)).execute(),
        )

        verify(exactly = 0) { repository.save(any()) }
        verify(exactly = 0) { hasher.hash(any()) }
    }

    @Test
    fun createsAdminWhenPasswordIsAtMaxLength() {
        val saved = slot<UserAccount>()
        every { repository.getCount() } returns 0L
        every { hasher.hash(any()) } answers { "hashed-${firstArg<String>()}" }
        every { repository.save(capture(saved)) } answers { saved.captured }

        val maxPassword = "p".repeat(MAX_PASSWORD_LENGTH)

        assertEquals(BootstrapOutcome.CREATED, service("first@example.com", maxPassword).execute())

        verify(exactly = 1) { hasher.hash(maxPassword) }
        verify(exactly = 1) { repository.save(any()) }
    }

    @Test
    fun leavesPopulatedDatabaseUntouchedEvenWhenCredentialsAreSupplied() {
        every { repository.getCount() } returns 3L

        assertEquals(BootstrapOutcome.ALREADY_PROVISIONED, service("first@example.com", "s3cret").execute())

        verify(exactly = 0) { repository.save(any()) }
        verify(exactly = 0) { hasher.hash(any()) }
    }

    @Test
    fun takesBootstrapLockBeforeCountingAccounts() {
        every { repository.getCount() } returns 1L

        service("first@example.com", "s3cret").execute()

        verifyOrder {
            repository.acquireBootstrapLock()
            repository.getCount()
        }
    }
}
