package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.SeedDefaultPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.repository.PanacheNotificationPreferenceRepository
import java.time.Instant
import java.time.LocalTime
import java.util.UUID

class UserRegisteredListenerTest {
    @Test
    fun forwardsStudentAndInstructorRegistrations() {
        val seed = mockk<SeedDefaultPreferencesUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c101")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000c102")
        every { seed.execute(any(), any()) } just runs
        val listener = UserRegisteredListener(seed)

        listener.onMessage(envelope("user.student.registered", UserRegisteredPayload(studentId = studentId, email = "a@b.c")))
        listener.onMessage(envelope("user.instructor.registered", UserRegisteredPayload(instructorId = instructorId, email = "c@d.e")))

        verify(exactly = 1) { seed.execute(studentId, "STUDENT") }
        verify(exactly = 1) { seed.execute(instructorId, "INSTRUCTOR") }
    }

    @Test
    fun replayedRegistrationForwardsSeedAgain() {
        val seed = mockk<SeedDefaultPreferencesUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000c103")
        every { seed.execute(any(), any()) } just runs
        val listener = UserRegisteredListener(seed)
        val message = envelope("user.student.registered", UserRegisteredPayload(studentId = studentId, email = "a@b.c"))

        listener.onMessage(message)
        listener.onMessage(message)

        verify(exactly = 2) { seed.execute(studentId, "STUDENT") }
    }

    private fun envelope(
        eventType: String,
        payload: UserRegisteredPayload,
    ) = UserRegisteredEnvelope(
        eventId = UUID.randomUUID(),
        eventType = eventType,
        occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
        version = "1.0",
        source = "user-service",
        payload = payload,
    )
}

@QuarkusTest
class UserRegisteredListenerDatabaseTest {
    @Inject
    lateinit var listener: UserRegisteredListener

    @Inject
    lateinit var repository: PanacheNotificationPreferenceRepository

    @Test
    @TestTransaction
    fun firstRegistrationCreatesStudentAndInstructorDefaults() {
        val studentId = UUID.randomUUID()
        val instructorId = UUID.randomUUID()

        listener.onMessage(registration("user.student.registered", UserRegisteredPayload(studentId = studentId)))
        listener.onMessage(registration("user.instructor.registered", UserRegisteredPayload(instructorId = instructorId)))
        repository.getSession().clear()

        val studentRows = repository.findAllForUser(studentId)
        assertEquals(7, studentRows.size)
        assertEquals(
            setOf(
                NotificationEventType.APPOINTMENT_CREATED,
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationEventType.TEST_SCHEDULED,
                NotificationEventType.TEST_REMINDER,
                NotificationEventType.TEST_RESULT_PUBLISHED,
                NotificationEventType.PAYMENT_DUE,
                NotificationEventType.PAYMENT_OVERDUE,
            ),
            studentRows.map { it.eventType }.toSet(),
        )
        assertTrue(studentRows.all { it.channel == NotificationChannel.EMAIL && it.enabled && it.quietHoursStart == null })

        val instructorRows = repository.findAllForUser(instructorId)
        assertEquals(
            setOf(NotificationEventType.APPOINTMENT_CREATED, NotificationEventType.CLASS_SESSION_SCHEDULED),
            instructorRows.map { it.eventType }.toSet(),
        )
        assertTrue(instructorRows.all { it.channel == NotificationChannel.EMAIL && it.enabled })
    }

    @Test
    @TestTransaction
    fun replayedRegistrationLeavesSavedPreferenceAndRowCountUnchanged() {
        val studentId = UUID.randomUUID()
        val message = registration("user.student.registered", UserRegisteredPayload(studentId = studentId))
        listener.onMessage(message)
        val optedOut =
            NotificationPreference(
                studentId,
                NotificationEventType.APPOINTMENT_REMINDER,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(21, 30),
                quietHoursEnd = LocalTime.of(6, 15),
            )
        val storedOptedOut = repository.upsert(optedOut)
        repository.getSession().flush()

        listener.onMessage(message)
        repository.getSession().clear()

        assertEquals(7, repository.findAllForUser(studentId).size)
        assertEquals(
            storedOptedOut,
            repository.findOne(studentId, NotificationEventType.APPOINTMENT_REMINDER, NotificationChannel.EMAIL),
        )
    }

    @Test
    @TestTransaction
    fun lateRegistrationPreservesOptOutAndFillsMissingDefaults() {
        val studentId = UUID.randomUUID()
        val saved =
            NotificationPreference(
                studentId,
                NotificationEventType.PAYMENT_DUE,
                NotificationChannel.EMAIL,
                enabled = false,
                quietHoursStart = LocalTime.of(22, 0),
                quietHoursEnd = LocalTime.of(7, 0),
            )
        val storedSaved = repository.upsert(saved)
        repository.getSession().flush()

        listener.onMessage(registration("user.student.registered", UserRegisteredPayload(studentId = studentId)))
        repository.getSession().clear()

        val rows = repository.findAllForUser(studentId)
        assertEquals(7, rows.size)
        assertEquals(storedSaved, repository.findOne(studentId, NotificationEventType.PAYMENT_DUE, NotificationChannel.EMAIL))
        val filled = rows.filter { it.eventType != NotificationEventType.PAYMENT_DUE }
        assertEquals(6, filled.size)
        assertTrue(filled.all { it.channel == NotificationChannel.EMAIL && it.enabled && it.quietHoursStart == null })
    }

    private fun registration(
        eventType: String,
        payload: UserRegisteredPayload,
    ) = UserRegisteredEnvelope(
        eventId = UUID.randomUUID(),
        eventType = eventType,
        occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
        version = "1.0",
        source = "user-service",
        payload = payload,
    )
}
