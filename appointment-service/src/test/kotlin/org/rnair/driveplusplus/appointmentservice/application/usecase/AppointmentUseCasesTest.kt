package org.rnair.driveplusplus.appointmentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentFinalStateException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentNotFoundException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InstructorUnavailableException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.InvalidAppointmentIntervalException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.PrematureCompletionException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlotId
import org.rnair.driveplusplus.appointmentservice.core.repository.AppointmentRepository
import org.rnair.driveplusplus.appointmentservice.core.repository.AvailabilityRepository
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

class AppointmentUseCasesTest {
    private val schoolZone: ZoneId = ZoneId.of("America/New_York")

    private fun slot(
        instructorId: UUID,
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) = AvailabilitySlot(AvailabilitySlotId(UUID.randomUUID()), instructorId, day, start, end)

    private fun fullDay(
        instructorId: UUID,
        day: DayOfWeek,
    ) = slot(instructorId, day, LocalTime.MIDNIGHT, LocalTime.of(23, 59))

    private fun availabilityRepo(
        instructorId: UUID,
        vararg slots: AvailabilitySlot,
    ): AvailabilityRepository {
        val repo = mockk<AvailabilityRepository>()
        every { repo.findForInstructor(instructorId) } returns slots.toList()
        return repo
    }

    private fun bookUseCase(
        repo: AppointmentRepository,
        publisher: DomainEventPublisher,
        availability: AvailabilityRepository,
    ) = BookAppointmentUseCase(repo, publisher, availability, schoolZone)

    private fun rescheduleUseCase(
        repo: AppointmentRepository,
        publisher: DomainEventPublisher,
        availability: AvailabilityRepository,
    ) = RescheduleAppointmentUseCase(repo, publisher, availability, schoolZone)

    @Test
    fun rejectsBookingWhenInstructorHasNoAvailabilityRecorded() {
        val instructorId = UUID.randomUUID()
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()

        assertThrows<InstructorUnavailableException> {
            bookUseCase(repo, publisher, availabilityRepo(instructorId)).execute(
                UUID.randomUUID(),
                instructorId,
                start,
                end,
                null,
            )
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    private fun bookableMocks(): Pair<AppointmentRepository, DomainEventPublisher> {
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.overlapsExisting(any(), any(), any(), any()) } returns false
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs
        return repo to publisher
    }

    private fun bookWith(
        instructorId: UUID,
        start: Instant,
        end: Instant,
        vararg slots: AvailabilitySlot,
    ): Appointment {
        val (repo, publisher) = bookableMocks()
        return bookUseCase(repo, publisher, availabilityRepo(instructorId, *slots)).execute(
            UUID.randomUUID(),
            instructorId,
            start,
            end,
            null,
        )
    }

    @Test
    fun bookingFittingExactlyInsideAvailabilityIsAccepted() {
        val instructorId = UUID.randomUUID()
        val saved =
            bookWith(
                instructorId,
                Instant.parse("2026-11-02T14:00:00Z"),
                Instant.parse("2026-11-02T17:00:00Z"),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)),
            )
        assertEquals(Instant.parse("2026-11-02T14:00:00Z"), saved.startAt)
    }

    @Test
    fun bookingStartingBeforeAvailabilityIsRejected() {
        val instructorId = UUID.randomUUID()
        val (repo, publisher) = bookableMocks()
        assertThrows<InstructorUnavailableException> {
            bookUseCase(
                repo,
                publisher,
                availabilityRepo(
                    instructorId,
                    slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)),
                ),
            ).execute(UUID.randomUUID(), instructorId, Instant.parse("2026-11-02T13:00:00Z"), Instant.parse("2026-11-02T14:00:00Z"), null)
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun bookingCrossingAGapInAvailabilityIsRejected() {
        val instructorId = UUID.randomUUID()
        assertThrows<InstructorUnavailableException> {
            bookWith(
                instructorId,
                Instant.parse("2026-11-02T15:00:00Z"),
                Instant.parse("2026-11-02T18:30:00Z"),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(13, 0), LocalTime.of(17, 0)),
            )
        }
    }

    @Test
    fun bookingSpanningAdjacentSlotsIsAccepted() {
        val instructorId = UUID.randomUUID()
        val saved =
            bookWith(
                instructorId,
                Instant.parse("2026-11-02T16:00:00Z"),
                Instant.parse("2026-11-02T18:00:00Z"),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(12, 0), LocalTime.of(17, 0)),
            )
        assertEquals(Instant.parse("2026-11-02T18:00:00Z"), saved.endAt)
    }

    @Test
    fun bookingCrossingLocalMidnightNeedsCoverageOnBothDays() {
        val instructorId = UUID.randomUUID()
        val saved =
            bookWith(
                instructorId,
                Instant.parse("2026-11-03T01:00:00Z"),
                Instant.parse("2026-11-03T06:00:00Z"),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(20, 0), LocalTime.MIDNIGHT),
                slot(instructorId, DayOfWeek.TUESDAY, LocalTime.MIDNIGHT, LocalTime.of(2, 0)),
            )
        assertEquals(Instant.parse("2026-11-03T06:00:00Z"), saved.endAt)
        assertThrows<InstructorUnavailableException> {
            bookWith(
                instructorId,
                Instant.parse("2026-11-03T01:00:00Z"),
                Instant.parse("2026-11-03T06:00:00Z"),
                slot(instructorId, DayOfWeek.MONDAY, LocalTime.of(20, 0), LocalTime.MIDNIGHT),
            )
        }
    }

    @Test
    fun zeroLengthAndInvertedBookingsAreRejectedBeforeAnyLookup() {
        val instructorId = UUID.randomUUID()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val useCase = bookUseCase(repo, publisher, mockk())
        val start = Instant.parse("2026-11-02T14:00:00Z")
        assertThrows<InvalidAppointmentIntervalException> {
            useCase.execute(UUID.randomUUID(), instructorId, start, start, null)
        }
        assertThrows<InvalidAppointmentIntervalException> {
            useCase.execute(UUID.randomUUID(), instructorId, start, start.minusSeconds(3600), null)
        }
        verify(exactly = 0) { repo.overlapsExisting(any(), any(), any(), any()) }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rescheduleRejectsWhenInstructorHasNoAvailabilityRecorded() {
        val existing = appointment()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<InstructorUnavailableException> {
            rescheduleUseCase(repo, publisher, availabilityRepo(existing.instructorId))
                .execute(existing.id, Instant.parse("2026-11-03T14:00:00Z"), Instant.parse("2026-11-03T15:00:00Z"))
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rescheduleRejectsInvertedInterval() {
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        assertThrows<InvalidAppointmentIntervalException> {
            rescheduleUseCase(repo, publisher, mockk()).execute(
                AppointmentId(UUID.randomUUID()),
                Instant.parse("2026-11-03T15:00:00Z"),
                Instant.parse("2026-11-03T14:00:00Z"),
            )
        }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun springForwardBookingUsesSchoolWallClock() {
        val instructorId = UUID.randomUUID()
        // 2026-03-08 in America/New_York: 02:00 EST jumps to 03:00 EDT.
        // 06:00Z is 01:00 EST and 07:00Z is 03:00 EDT, a one-hour lesson that
        // ends exactly at the jump, so a slot until 02:00 covers it.
        val saved =
            bookWith(
                instructorId,
                Instant.parse("2026-03-08T06:00:00Z"),
                Instant.parse("2026-03-08T07:00:00Z"),
                slot(instructorId, DayOfWeek.SUNDAY, LocalTime.MIDNIGHT, LocalTime.of(2, 0)),
            )
        assertEquals(Instant.parse("2026-03-08T07:00:00Z"), saved.endAt)
        // Slots meeting either side of the jump cover 06:30Z-07:30Z (01:30 EST to
        // 03:30 EDT) continuously in real time; the nonexistent hour is not a gap.
        bookWith(
            instructorId,
            Instant.parse("2026-03-08T06:30:00Z"),
            Instant.parse("2026-03-08T07:30:00Z"),
            slot(instructorId, DayOfWeek.SUNDAY, LocalTime.of(1, 0), LocalTime.of(2, 0)),
            slot(instructorId, DayOfWeek.SUNDAY, LocalTime.of(3, 0), LocalTime.of(4, 0)),
        )
        assertThrows<InstructorUnavailableException> {
            bookWith(
                instructorId,
                Instant.parse("2026-03-08T06:30:00Z"),
                Instant.parse("2026-03-08T07:30:00Z"),
                slot(instructorId, DayOfWeek.SUNDAY, LocalTime.MIDNIGHT, LocalTime.of(2, 0)),
            )
        }
    }

    @Test
    fun fallBackBookingUsesSchoolWallClock() {
        val instructorId = UUID.randomUUID()
        // 2026-11-01 in America/New_York: 01:00-02:00 happens twice.
        // 04:30Z is 00:30 EDT and 06:30Z is 01:30 EST, a two-hour lesson.
        val saved =
            bookWith(
                instructorId,
                Instant.parse("2026-11-01T04:30:00Z"),
                Instant.parse("2026-11-01T06:30:00Z"),
                slot(instructorId, DayOfWeek.SUNDAY, LocalTime.MIDNIGHT, LocalTime.of(2, 0)),
            )
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), saved.endAt)
        // Both ends inside the repeated hour: 05:30Z is 01:30 EDT and 06:15Z is
        // 01:15 EST. The end wall time is earlier than the start wall time, but
        // the slot covers both passes through 01:00-02:00.
        bookWith(
            instructorId,
            Instant.parse("2026-11-01T05:30:00Z"),
            Instant.parse("2026-11-01T06:15:00Z"),
            slot(instructorId, DayOfWeek.SUNDAY, LocalTime.MIDNIGHT, LocalTime.of(2, 0)),
        )
        // 05:00Z-06:00Z reads 01:00 to 01:00 on the wall clock (the repeated
        // hour): with no availability recorded it must still be rejected.
        assertThrows<InstructorUnavailableException> {
            bookWith(
                instructorId,
                Instant.parse("2026-11-01T05:00:00Z"),
                Instant.parse("2026-11-01T06:00:00Z"),
            )
        }
        // And a slot covering only the first pass (checked as wall times
        // 01:00-02:00 twice, it is the same slot) cannot hide a missing slot:
        // 04:00Z-06:00Z (00:00 EDT to 01:00 EST) needs the 01:00-02:00 pass too.
        assertThrows<InstructorUnavailableException> {
            bookWith(
                instructorId,
                Instant.parse("2026-11-01T04:00:00Z"),
                Instant.parse("2026-11-01T06:00:00Z"),
                slot(instructorId, DayOfWeek.SUNDAY, LocalTime.MIDNIGHT, LocalTime.of(1, 0)),
            )
        }
    }

    @Test
    fun booksAppointmentAndPublishesCreatedEvent() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000009101")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000009102")
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.overlapsExisting(instructorId, start, end, null) } returns false
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val saved =
            bookUseCase(repo, publisher, availabilityRepo(instructorId, fullDay(instructorId, DayOfWeek.MONDAY)))
                .execute(studentId, instructorId, start, end, "School gate")

        assertEquals(studentId, saved.studentId)
        assertEquals(instructorId, saved.instructorId)
        assertEquals(null, saved.vehicleId)
        assertEquals(AppointmentStatus.CONFIRMED, saved.status)
        assertEquals("School gate", saved.pickupLocation)
        assertEquals("appointment.created", envelope.captured.eventType)
        val payload = envelope.captured.payload as AppointmentCreatedPayload
        assertEquals(saved.id.value, payload.appointmentId)
        assertEquals(studentId, payload.studentId)
        assertEquals(instructorId, payload.instructorId)
        assertEquals(start, payload.startAt)
    }

    @Test
    fun throwsWhenBookingOverlapsAndPublishesNothing() {
        val instructorId = UUID.randomUUID()
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.overlapsExisting(instructorId, start, end, null) } returns true

        assertThrows<SlotConflictException> {
            bookUseCase(repo, publisher, availabilityRepo(instructorId, fullDay(instructorId, DayOfWeek.MONDAY)))
                .execute(UUID.randomUUID(), instructorId, start, end, null)
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun reschedulesAppointmentExcludingItselfAndPublishesEvent() {
        val existing = appointment()
        val newStart = Instant.parse("2026-11-03T14:00:00Z")
        val newEnd = Instant.parse("2026-11-03T15:00:00Z")
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id) } returns false
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val updated =
            rescheduleUseCase(
                repo,
                publisher,
                availabilityRepo(
                    existing.instructorId,
                    fullDay(existing.instructorId, DayOfWeek.MONDAY),
                    fullDay(existing.instructorId, DayOfWeek.TUESDAY),
                ),
            ).execute(existing.id, newStart, newEnd)

        assertEquals(newStart, updated.startAt)
        assertEquals(newEnd, updated.endAt)
        assertEquals(AppointmentStatus.RESCHEDULED, updated.status)
        assertEquals("appointment.rescheduled", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any>
        assertEquals(existing.id.value, payload["appointmentId"])
        assertEquals(existing.startAt, payload["oldStart"])
        assertEquals(newStart, payload["newStart"])
        verify(exactly = 1) { repo.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id) }
    }

    @Test
    fun reschedulingToANewStartClearsThePreviousReminder() {
        val reminderSentAt = Instant.parse("2026-11-01T14:00:00Z")
        val reminderEventId = UUID.randomUUID()
        val existing =
            appointment().copy(reminderSentAt = reminderSentAt, reminderEventId = reminderEventId)
        val newStart = Instant.parse("2026-11-03T14:00:00Z")
        val newEnd = Instant.parse("2026-11-03T15:00:00Z")
        val saved = slot<Appointment>()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id) } returns false
        every { repo.save(capture(saved)) } answers { saved.captured }
        every { publisher.publish(capture(envelope)) } just runs

        rescheduleUseCase(
            repo,
            publisher,
            availabilityRepo(
                existing.instructorId,
                fullDay(existing.instructorId, DayOfWeek.TUESDAY),
            ),
        ).execute(existing.id, newStart, newEnd)

        assertEquals(null, saved.captured.reminderSentAt)
        assertEquals(null, saved.captured.reminderEventId)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any?>
        assertEquals(reminderEventId, payload["supersededReminderEventId"])
    }

    @Test
    fun reschedulingWithTheSameStartPreservesThePreviousReminder() {
        val reminderSentAt = Instant.parse("2026-11-01T14:00:00Z")
        val reminderEventId = UUID.randomUUID()
        val existing =
            appointment().copy(reminderSentAt = reminderSentAt, reminderEventId = reminderEventId)
        val newEnd = Instant.parse("2026-11-02T16:00:00Z")
        val saved = slot<Appointment>()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.overlapsExisting(existing.instructorId, existing.startAt, newEnd, existing.id) } returns false
        every { repo.save(capture(saved)) } answers { saved.captured }
        every { publisher.publish(any()) } just runs

        rescheduleUseCase(
            repo,
            publisher,
            availabilityRepo(existing.instructorId, fullDay(existing.instructorId, DayOfWeek.MONDAY)),
        ).execute(existing.id, existing.startAt, newEnd)

        assertEquals(reminderSentAt, saved.captured.reminderSentAt)
        assertEquals(reminderEventId, saved.captured.reminderEventId)
    }

    @Test
    fun throwsWhenReschedulingOntoAnotherBooking() {
        val existing = appointment()
        val newStart = Instant.parse("2026-11-03T14:00:00Z")
        val newEnd = Instant.parse("2026-11-03T15:00:00Z")
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id) } returns true

        assertThrows<SlotConflictException> {
            rescheduleUseCase(
                repo,
                publisher,
                availabilityRepo(existing.instructorId, fullDay(existing.instructorId, DayOfWeek.TUESDAY)),
            ).execute(existing.id, newStart, newEnd)
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenReschedulingMissingAppointment() {
        val id = AppointmentId(UUID.randomUUID())
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(id) } returns null

        assertThrows<AppointmentNotFoundException> {
            rescheduleUseCase(repo, publisher, mockk()).execute(
                id,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-11-03T15:00:00Z"),
            )
        }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun cancelsAppointmentAndPublishesEvent() {
        val existing = appointment()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.updateStatus(existing.id, AppointmentStatus.CANCELLED) } just runs
        every { publisher.publish(capture(envelope)) } just runs

        CancelAppointmentUseCase(repo, publisher).execute(existing.id)

        assertEquals("appointment.cancelled", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, UUID>
        assertEquals(existing.id.value, payload["appointmentId"])
        assertEquals(existing.studentId, payload["studentId"])
    }

    @Test
    fun cancelsRescheduledAppointmentAndPublishesEvent() {
        val existing = appointment().copy(status = AppointmentStatus.RESCHEDULED)
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.updateStatus(existing.id, AppointmentStatus.CANCELLED) } just runs
        every { publisher.publish(any()) } just runs

        CancelAppointmentUseCase(repo, publisher).execute(existing.id)

        verify(exactly = 1) { repo.updateStatus(existing.id, AppointmentStatus.CANCELLED) }
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun reschedulesAlreadyRescheduledAppointment() {
        val existing = appointment().copy(status = AppointmentStatus.RESCHEDULED)
        val newStart = Instant.parse("2026-11-03T14:00:00Z")
        val newEnd = Instant.parse("2026-11-03T15:00:00Z")
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.overlapsExisting(existing.instructorId, newStart, newEnd, existing.id) } returns false
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs

        val updated =
            rescheduleUseCase(
                repo,
                publisher,
                availabilityRepo(existing.instructorId, fullDay(existing.instructorId, DayOfWeek.TUESDAY)),
            ).execute(existing.id, newStart, newEnd)

        assertEquals(AppointmentStatus.RESCHEDULED, updated.status)
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenCancellingMissingAppointment() {
        val id = AppointmentId(UUID.randomUUID())
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(id) } returns null

        assertThrows<AppointmentNotFoundException> { CancelAppointmentUseCase(repo, publisher).execute(id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun completesAppointmentWithoutPublishing() {
        val existing = appointment().copy(endAt = Instant.now().minusSeconds(3600))
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) } just runs

        CompleteAppointmentUseCase(repo, Clock.systemUTC()).execute(existing.id)

        verify(exactly = 1) { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) }
    }

    @Test
    fun completesRescheduledAppointmentAtOrAfterItsEnd() {
        val existing =
            appointment().copy(
                status = AppointmentStatus.RESCHEDULED,
                endAt = Instant.now().minusSeconds(1),
            )
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) } just runs

        CompleteAppointmentUseCase(repo, Clock.systemUTC()).execute(existing.id)

        verify(exactly = 1) { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) }
    }

    @Test
    fun throwsWhenCompletingMissingAppointment() {
        val id = AppointmentId(UUID.randomUUID())
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(id) } returns null

        assertThrows<AppointmentNotFoundException> { CompleteAppointmentUseCase(repo, Clock.systemUTC()).execute(id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun rescheduleOfTerminalAppointmentIsRejectedWithoutSavingOrPublishing() {
        val existing = appointment().copy(status = AppointmentStatus.CANCELLED)
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<AppointmentFinalStateException> {
            rescheduleUseCase(repo, publisher, mockk()).execute(
                existing.id,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-11-03T15:00:00Z"),
            )
        }
        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun cancelOfTerminalAppointmentIsRejectedWithoutUpdatingOrPublishing() {
        val existing = appointment().copy(status = AppointmentStatus.COMPLETED)
        val repo = mockk<AppointmentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<AppointmentFinalStateException> { CancelAppointmentUseCase(repo, publisher).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun completeBeforeScheduledEndIsRejectedWithoutUpdating() {
        val existing = appointment().copy(endAt = Instant.now().plusSeconds(60))
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<PrematureCompletionException> { CompleteAppointmentUseCase(repo, Clock.systemUTC()).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun completesExactlyAtTheScheduledEnd() {
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val existing = appointment().copy(endAt = end)
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing
        every { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) } just runs

        CompleteAppointmentUseCase(repo, Clock.fixed(end, java.time.ZoneOffset.UTC)).execute(existing.id)

        verify(exactly = 1) { repo.updateStatus(existing.id, AppointmentStatus.COMPLETED) }
    }

    @Test
    fun completeOneNanosecondBeforeTheEndIsRejected() {
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val existing = appointment().copy(endAt = end)
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<PrematureCompletionException> {
            CompleteAppointmentUseCase(repo, Clock.fixed(end.minusNanos(1), java.time.ZoneOffset.UTC)).execute(existing.id)
        }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun completeOfTerminalAppointmentIsRejectedWithoutUpdating() {
        val existing =
            appointment().copy(
                status = AppointmentStatus.NO_SHOW,
                endAt = Instant.now().minusSeconds(3600),
            )
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentIdForUpdate(existing.id) } returns existing

        assertThrows<AppointmentFinalStateException> { CompleteAppointmentUseCase(repo, Clock.systemUTC()).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun listsAppointmentsWithFilters() {
        val studentId = UUID.randomUUID()
        val from = Instant.parse("2026-11-01T00:00:00Z")
        val expected = listOf(appointment(studentId))
        val repo = mockk<AppointmentRepository>()
        every { repo.list(studentId, null, from, null) } returns expected

        assertEquals(expected, ListAppointmentsUseCase(repo).execute(studentId, null, from, null))
    }

    @Test
    fun getsAppointmentById() {
        val expected = appointment()
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentId(expected.id) } returns expected

        assertEquals(expected, GetAppointmentUseCase(repo).execute(expected.id))
    }

    @Test
    fun throwsWhenGettingMissingAppointment() {
        val id = AppointmentId(UUID.randomUUID())
        val repo = mockk<AppointmentRepository>()
        every { repo.findByAppointmentId(id) } returns null

        assertThrows<AppointmentNotFoundException> { GetAppointmentUseCase(repo).execute(id) }
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        assertNoFrameworkAnnotations(
            BookAppointmentUseCase::class.java,
            RescheduleAppointmentUseCase::class.java,
            CancelAppointmentUseCase::class.java,
            CompleteAppointmentUseCase::class.java,
            GetAppointmentUseCase::class.java,
            ListAppointmentsUseCase::class.java,
        )
    }

    @Test
    fun coreAndApplicationSourcesReferenceNoFrameworkPackages() {
        assertCoreAndApplicationSourcesHaveNoFrameworkImports()
    }

    private fun appointment(studentId: UUID = UUID.fromString("00000000-0000-0000-0000-000000009201")) =
        Appointment(
            id = AppointmentId(UUID.fromString("00000000-0000-0000-0000-000000009210")),
            studentId = studentId,
            instructorId = UUID.fromString("00000000-0000-0000-0000-000000009202"),
            vehicleId = null,
            startAt = Instant.parse("2026-11-02T14:00:00Z"),
            endAt = Instant.parse("2026-11-02T15:00:00Z"),
            pickupLocation = "School gate",
        )
}
