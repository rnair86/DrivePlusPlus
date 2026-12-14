package org.rnair.driveplusplus.appointmentservice.web.api

import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import io.quarkus.security.identity.SecurityIdentity
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.appointmentservice.application.usecase.BookAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CancelAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.CompleteAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.ListAppointmentsUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.RescheduleAppointmentUseCase
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentFinalStateException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.AppointmentNotFoundException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.PrematureCompletionException
import org.rnair.driveplusplus.appointmentservice.core.exceptions.SlotConflictException
import org.rnair.driveplusplus.appointmentservice.core.models.Appointment
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentId
import org.rnair.driveplusplus.appointmentservice.core.models.AppointmentStatus
import org.rnair.driveplusplus.appointmentservice.web.dtos.BookAppointmentRequest
import org.rnair.driveplusplus.appointmentservice.web.dtos.RescheduleAppointmentRequest
import java.security.Principal
import java.time.Instant
import java.util.UUID

class AppointmentResourceTest {
    @Test
    fun booksAppointmentAndReturnsCreatedStatus() {
        val book = mockk<BookAppointmentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000009501")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000009502")
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        every { book.execute(any(), any(), any(), any(), any()) } returns appointment(studentId, instructorId, start, end)

        val response = resource(book = book).book(BookAppointmentRequest(studentId, instructorId, start, end, "School gate"))

        assertEquals(201, response.status)
        verify(exactly = 1) { book.execute(studentId, instructorId, start, end, "School gate") }
    }

    @Test
    fun propagatesSlotConflict() {
        val book = mockk<BookAppointmentUseCase>()
        val instructorId = UUID.randomUUID()
        every { book.execute(any(), any(), any(), any(), any()) } throws SlotConflictException(instructorId)

        assertThrows<SlotConflictException> {
            resource(book = book).book(
                BookAppointmentRequest(
                    UUID.randomUUID(),
                    instructorId,
                    Instant.parse("2026-11-02T14:00:00Z"),
                    Instant.parse("2026-11-02T15:00:00Z"),
                    null,
                ),
            )
        }
    }

    @Test
    fun listsAppointmentsWithFilters() {
        val list = mockk<ListAppointmentsUseCase>()
        val studentId = UUID.randomUUID()
        val from = Instant.parse("2026-11-01T00:00:00Z")
        every { list.execute(studentId, null, from, null) } returns emptyList()

        val result = resource(list = list).list(studentId, null, from, null)

        assertEquals(emptyList<Any>(), result)
        verify(exactly = 1) { list.execute(studentId, null, from, null) }
    }

    @Test
    fun reschedulesAppointment() {
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val get = mockk<GetAppointmentUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-000000009510")
        val start = Instant.parse("2026-11-03T14:00:00Z")
        val end = Instant.parse("2026-11-03T15:00:00Z")
        every { get.execute(AppointmentId(id)) } returns
            appointment(UUID.randomUUID(), UUID.randomUUID(), start, end, AppointmentId(id))
        every { reschedule.execute(any(), any(), any()) } returns
            appointment(UUID.randomUUID(), UUID.randomUUID(), start, end, AppointmentId(id), AppointmentStatus.RESCHEDULED)

        val response = resource(reschedule = reschedule, get = get).reschedule(id, RescheduleAppointmentRequest(start, end))

        assertEquals(start, response.startAt)
        assertEquals("RESCHEDULED", response.status)
        verify(exactly = 1) { reschedule.execute(AppointmentId(id), start, end) }
    }

    @Test
    fun cancelsAppointmentAndReturnsNoContent() {
        val cancel = mockk<CancelAppointmentUseCase>()
        val get = mockk<GetAppointmentUseCase>()
        val id = UUID.randomUUID()
        every { get.execute(AppointmentId(id)) } returns
            appointment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-11-03T15:00:00Z"),
                AppointmentId(id),
            )
        every { cancel.execute(AppointmentId(id)) } just runs

        val response = resource(cancel = cancel, get = get).cancel(id)

        assertEquals(204, response.status)
    }

    @Test
    fun completesAppointmentAndReturnsNoContent() {
        val complete = mockk<CompleteAppointmentUseCase>()
        val get = mockk<GetAppointmentUseCase>()
        val id = UUID.randomUUID()
        every { get.execute(AppointmentId(id)) } returns
            appointment(
                UUID.randomUUID(),
                UUID.randomUUID(),
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-11-03T15:00:00Z"),
                AppointmentId(id),
            )
        every { complete.execute(AppointmentId(id)) } just runs

        val response = resource(complete = complete, get = get).complete(id)

        assertEquals(204, response.status)
        verify(exactly = 1) { complete.execute(AppointmentId(id)) }
    }

    @Test
    fun studentBooksOnlyForSelfAndRejectedCallersNeverBook() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095a1")
        val otherId = UUID.fromString("00000000-0000-0000-0000-0000000095a2")
        val start = Instant.parse("2026-11-02T14:00:00Z")
        val end = Instant.parse("2026-11-02T15:00:00Z")
        val book = mockk<BookAppointmentUseCase>()
        every { book.execute(any(), any(), any(), any(), any()) } returns
            appointment(studentId, UUID.randomUUID(), start, end)
        val api = resource(book = book, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertEquals(201, api.book(BookAppointmentRequest(studentId, UUID.randomUUID(), start, end, null)).status)
        verify(exactly = 1) { book.execute(eq(studentId), any(), eq(start), eq(end), isNull()) }

        val nonJwt =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("STUDENT")
                every { principal } returns Principal { studentId.toString() }
            }
        val callers =
            listOf(
                identity(setOf("STUDENT"), otherId.toString()),
                identity(setOf("INSTRUCTOR"), studentId.toString()),
                identity(setOf("INSTRUCTOR", "STUDENT"), studentId.toString()),
                identity(emptySet(), studentId.toString()),
                identity(setOf("STUDENT"), null),
                identity(setOf("STUDENT"), studentId.toString().uppercase()),
                nonJwt,
            )
        callers.forEach { who ->
            val rejectedBook = mockk<BookAppointmentUseCase>()
            every { rejectedBook.execute(any(), any(), any(), any(), any()) } returns
                appointment(studentId, UUID.randomUUID(), start, end)
            val rejected = resource(book = rejectedBook, identity = who)
            assertThrows<ForbiddenException> {
                rejected.book(BookAppointmentRequest(studentId, UUID.randomUUID(), start, end, null))
            }
            verify(exactly = 0) { rejectedBook.execute(any(), any(), any(), any(), any()) }
        }
    }

    @Test
    fun listsAreScopedToTheCaller() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095b1")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095b2")
        val otherId = UUID.fromString("00000000-0000-0000-0000-0000000095b3")
        val from = Instant.parse("2026-11-01T00:00:00Z")

        // Student with no filter is scoped to self; explicit self filter passes through.
        val studentList = mockk<ListAppointmentsUseCase>()
        every { studentList.execute(any(), any(), any(), any()) } returns emptyList()
        val studentApi = resource(list = studentList, identity = identity(setOf("STUDENT"), studentId.toString()))
        studentApi.list(null, instructorId, from, null)
        studentApi.list(studentId, null, null, null)
        verify(exactly = 1) { studentList.execute(studentId, instructorId, from, null) }
        verify(exactly = 1) { studentList.execute(studentId, null, null, null) }
        assertThrows<ForbiddenException> { studentApi.list(otherId, null, null, null) }
        verify(exactly = 2) { studentList.execute(any(), any(), any(), any()) }

        // Instructor with no filter is scoped to self; a student filter still applies within that scope.
        val instructorList = mockk<ListAppointmentsUseCase>()
        every { instructorList.execute(any(), any(), any(), any()) } returns emptyList()
        val instructorApi = resource(list = instructorList, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))
        instructorApi.list(studentId, null, null, null)
        instructorApi.list(null, instructorId, null, null)
        verify(exactly = 1) { instructorList.execute(studentId, instructorId, null, null) }
        verify(exactly = 1) { instructorList.execute(null, instructorId, null, null) }
        assertThrows<ForbiddenException> { instructorApi.list(null, otherId, null, null) }
        verify(exactly = 2) { instructorList.execute(any(), any(), any(), any()) }

        // Roleless and non-JWT callers are denied, including with no filters.
        val nonJwt =
            mockk<SecurityIdentity> {
                every { roles } returns setOf("STUDENT")
                every { principal } returns Principal { studentId.toString() }
            }
        listOf(identity(emptySet(), studentId.toString()), identity(setOf("STUDENT"), null), nonJwt).forEach { who ->
            val rejectedList = mockk<ListAppointmentsUseCase>()
            every { rejectedList.execute(any(), any(), any(), any()) } returns emptyList()
            assertThrows<ForbiddenException> { resource(list = rejectedList, identity = who).list(null, null, null, null) }
            verify(exactly = 0) { rejectedList.execute(any(), any(), any(), any()) }
        }
    }

    @Test
    fun studentReschedulesAndCancelsOnlyOwnAppointments() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095c1")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095c2")
        val id = UUID.fromString("00000000-0000-0000-0000-0000000095c3")
        val start = Instant.parse("2026-11-03T14:00:00Z")
        val end = Instant.parse("2026-11-03T15:00:00Z")
        val stored = appointment(studentId, instructorId, start, end, AppointmentId(id))

        val get = mockk<GetAppointmentUseCase>()
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val cancel = mockk<CancelAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns stored
        every { reschedule.execute(any(), any(), any()) } returns stored.copy(status = AppointmentStatus.RESCHEDULED)
        every { cancel.execute(AppointmentId(id)) } just runs
        val own = resource(get = get, reschedule = reschedule, cancel = cancel, identity = identity(setOf("STUDENT"), studentId.toString()))
        assertEquals("RESCHEDULED", own.reschedule(id, RescheduleAppointmentRequest(start, end)).status)
        assertEquals(204, own.cancel(id).status)

        // Another student's appointment, and any instructor mutation, are denied before the use cases run.
        val otherGet = mockk<GetAppointmentUseCase>()
        val otherReschedule = mockk<RescheduleAppointmentUseCase>()
        val otherCancel = mockk<CancelAppointmentUseCase>()
        every { otherGet.execute(AppointmentId(id)) } returns stored
        every { otherReschedule.execute(any(), any(), any()) } returns stored
        every { otherCancel.execute(any()) } just runs
        val otherStudent =
            resource(
                get = otherGet,
                reschedule = otherReschedule,
                cancel = otherCancel,
                identity = identity(setOf("STUDENT"), UUID.randomUUID().toString()),
            )
        assertThrows<ForbiddenException> { otherStudent.reschedule(id, RescheduleAppointmentRequest(start, end)) }
        assertThrows<ForbiddenException> { otherStudent.cancel(id) }

        val instructorGet = mockk<GetAppointmentUseCase>()
        val instructorReschedule = mockk<RescheduleAppointmentUseCase>()
        val instructorCancel = mockk<CancelAppointmentUseCase>()
        every { instructorGet.execute(AppointmentId(id)) } returns stored
        every { instructorReschedule.execute(any(), any(), any()) } returns stored
        every { instructorCancel.execute(any()) } just runs
        val instructor =
            resource(
                get = instructorGet,
                reschedule = instructorReschedule,
                cancel = instructorCancel,
                identity = identity(setOf("INSTRUCTOR"), instructorId.toString()),
            )
        assertThrows<ForbiddenException> { instructor.reschedule(id, RescheduleAppointmentRequest(start, end)) }
        assertThrows<ForbiddenException> { instructor.cancel(id) }

        verify(exactly = 0) { otherReschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { otherCancel.execute(any()) }
        verify(exactly = 0) { instructorReschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { instructorCancel.execute(any()) }
    }

    @Test
    fun onlyAdminOrAssignedInstructorCompletes() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095d1")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095d2")
        val id = UUID.fromString("00000000-0000-0000-0000-0000000095d3")
        val stored =
            appointment(
                studentId,
                instructorId,
                Instant.parse("2026-11-03T14:00:00Z"),
                Instant.parse("2026-11-03T15:00:00Z"),
                AppointmentId(id),
            )

        val get = mockk<GetAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns stored
        every { complete.execute(AppointmentId(id)) } just runs
        val assigned = resource(get = get, complete = complete, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))
        assertEquals(204, assigned.complete(id).status)
        verify(exactly = 1) { complete.execute(AppointmentId(id)) }

        // The student on the appointment and any other instructor are denied.
        listOf(
            identity(setOf("STUDENT"), studentId.toString()),
            identity(setOf("INSTRUCTOR"), UUID.randomUUID().toString()),
            identity(emptySet(), instructorId.toString()),
        ).forEach { who ->
            val rejectedGet = mockk<GetAppointmentUseCase>()
            val rejectedComplete = mockk<CompleteAppointmentUseCase>()
            every { rejectedGet.execute(AppointmentId(id)) } returns stored
            every { rejectedComplete.execute(any()) } just runs
            assertThrows<ForbiddenException> { resource(get = rejectedGet, complete = rejectedComplete, identity = who).complete(id) }
            verify(exactly = 0) { rejectedComplete.execute(any()) }
        }
    }

    @Test
    fun missingAppointmentIs404ForAdminAnd403ForOthers() {
        val id = UUID.randomUUID()
        val adminGet = mockk<GetAppointmentUseCase>()
        every { adminGet.execute(AppointmentId(id)) } throws AppointmentNotFoundException(AppointmentId(id))
        assertThrows<AppointmentNotFoundException> {
            resource(get = adminGet).reschedule(id, RescheduleAppointmentRequest(Instant.now(), Instant.now()))
        }

        val studentId = UUID.randomUUID()
        val studentGet = mockk<GetAppointmentUseCase>()
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val cancel = mockk<CancelAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { studentGet.execute(AppointmentId(id)) } throws AppointmentNotFoundException(AppointmentId(id))
        every { reschedule.execute(any(), any(), any()) } returns
            appointment(studentId, UUID.randomUUID(), Instant.now(), Instant.now(), AppointmentId(id))
        every { cancel.execute(any()) } just runs
        every { complete.execute(any()) } just runs
        val api =
            resource(
                get = studentGet,
                reschedule = reschedule,
                cancel = cancel,
                complete = complete,
                identity = identity(setOf("STUDENT"), studentId.toString()),
            )
        assertThrows<ForbiddenException> { api.reschedule(id, RescheduleAppointmentRequest(Instant.now(), Instant.now())) }
        assertThrows<ForbiddenException> { api.cancel(id) }

        val instructorGet = mockk<GetAppointmentUseCase>()
        val instructorComplete = mockk<CompleteAppointmentUseCase>()
        every { instructorGet.execute(AppointmentId(id)) } throws AppointmentNotFoundException(AppointmentId(id))
        every { instructorComplete.execute(any()) } just runs
        val instructorApi =
            resource(
                get = instructorGet,
                complete = instructorComplete,
                identity = identity(setOf("INSTRUCTOR"), UUID.randomUUID().toString()),
            )
        assertThrows<ForbiddenException> { instructorApi.complete(id) }
        verify(exactly = 0) { reschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { cancel.execute(any()) }
        verify(exactly = 0) { complete.execute(any()) }
        verify(exactly = 0) { instructorComplete.execute(any()) }
    }

    @Test
    fun finalStateAppointmentsCannotBeMutatedAgain() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095e1")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095e2")
        val id = UUID.fromString("00000000-0000-0000-0000-0000000095e3")
        val start = Instant.parse("2026-11-03T14:00:00Z")
        val end = Instant.parse("2026-11-03T15:00:00Z")

        val completed = appointment(studentId, instructorId, start, end, AppointmentId(id), AppointmentStatus.COMPLETED)
        val get = mockk<GetAppointmentUseCase>()
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val cancel = mockk<CancelAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns completed
        every { reschedule.execute(any(), any(), any()) } returns completed
        every { cancel.execute(any()) } just runs
        val student =
            resource(get = get, reschedule = reschedule, cancel = cancel, identity = identity(setOf("STUDENT"), studentId.toString()))
        assertThrows<AppointmentFinalStateException> { student.reschedule(id, RescheduleAppointmentRequest(start, end)) }
        assertThrows<AppointmentFinalStateException> { student.cancel(id) }
        verify(exactly = 0) { reschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { cancel.execute(any()) }

        val cancelled = completed.copy(status = AppointmentStatus.CANCELLED)
        val instructorGet = mockk<GetAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { instructorGet.execute(AppointmentId(id)) } returns cancelled
        every { complete.execute(any()) } just runs
        val instructor =
            resource(get = instructorGet, complete = complete, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))
        assertThrows<AppointmentFinalStateException> { instructor.complete(id) }
        verify(exactly = 0) { complete.execute(any()) }
    }

    @Test
    fun noShowAppointmentCannotBeMutatedAgain() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095e4")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095e5")
        val id = UUID.fromString("00000000-0000-0000-0000-0000000095e6")
        val start = Instant.parse("2026-11-03T14:00:00Z")
        val end = Instant.parse("2026-11-03T15:00:00Z")
        val noShow = appointment(studentId, instructorId, start, end, AppointmentId(id), AppointmentStatus.NO_SHOW)

        val get = mockk<GetAppointmentUseCase>()
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val cancel = mockk<CancelAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns noShow
        val student =
            resource(
                get = get,
                reschedule = reschedule,
                cancel = cancel,
                complete = complete,
                identity = identity(setOf("STUDENT"), studentId.toString()),
            )
        assertThrows<AppointmentFinalStateException> { student.reschedule(id, RescheduleAppointmentRequest(start, end)) }
        assertThrows<AppointmentFinalStateException> { student.cancel(id) }

        val instructor =
            resource(get = get, complete = complete, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))
        assertThrows<AppointmentFinalStateException> { instructor.complete(id) }

        verify(exactly = 0) { reschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { cancel.execute(any()) }
        verify(exactly = 0) { complete.execute(any()) }
    }

    @Test
    fun prematureCompletionConflictPropagatesFromCompleteUseCase() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000095e7")
        val id = UUID.fromString("00000000-0000-0000-0000-0000000095e8")
        val start = Instant.now().plusSeconds(3600)
        val end = start.plusSeconds(3600)
        val confirmed = appointment(UUID.randomUUID(), instructorId, start, end, AppointmentId(id), AppointmentStatus.CONFIRMED)
        val get = mockk<GetAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns confirmed
        every { complete.execute(AppointmentId(id)) } throws PrematureCompletionException(AppointmentId(id), end)

        val instructor = resource(get = get, complete = complete, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))

        assertThrows<PrematureCompletionException> { instructor.complete(id) }
        verify(exactly = 1) { complete.execute(AppointmentId(id)) }
    }

    @Test
    fun nonCanonicalSubjectsCannotScopeLists() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-0000000095f1")
        listOf(
            identity(setOf("STUDENT"), studentId.toString().uppercase()),
            identity(setOf("INSTRUCTOR"), "1-2-3-4-5"),
        ).forEach { who ->
            val list = mockk<ListAppointmentsUseCase>()
            every { list.execute(any(), any(), any(), any()) } returns emptyList()
            assertThrows<ForbiddenException> { resource(list = list, identity = who).list(null, null, null, null) }
            verify(exactly = 0) { list.execute(any(), any(), any(), any()) }
        }
    }

    @Test
    fun dualRoleTokensScopeListsAsInstructorAndCannotRescheduleButCanComplete() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000960a")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-00000000960b")
        val id = UUID.fromString("00000000-0000-0000-0000-00000000960c")
        val start = Instant.parse("2026-11-03T14:00:00Z")
        val end = Instant.parse("2026-11-03T15:00:00Z")
        val stored = appointment(studentId, instructorId, start, end, AppointmentId(id))

        // List: instructor scoping wins for a dual-role token.
        val list = mockk<ListAppointmentsUseCase>()
        every { list.execute(any(), any(), any(), any()) } returns emptyList()
        val dualForList = resource(list = list, identity = identity(setOf("STUDENT", "INSTRUCTOR"), instructorId.toString()))
        dualForList.list(null, null, null, null)
        verify(exactly = 1) { list.execute(null, instructorId, null, null) }

        // Reschedule/cancel: dual-role is denied like an instructor.
        val get = mockk<GetAppointmentUseCase>()
        val reschedule = mockk<RescheduleAppointmentUseCase>()
        val cancel = mockk<CancelAppointmentUseCase>()
        every { get.execute(AppointmentId(id)) } returns stored
        every { reschedule.execute(any(), any(), any()) } returns stored
        every { cancel.execute(any()) } just runs
        val dualForMutations =
            resource(
                get = get,
                reschedule = reschedule,
                cancel = cancel,
                identity = identity(setOf("STUDENT", "INSTRUCTOR"), studentId.toString()),
            )
        assertThrows<ForbiddenException> { dualForMutations.reschedule(id, RescheduleAppointmentRequest(start, end)) }
        assertThrows<ForbiddenException> { dualForMutations.cancel(id) }
        verify(exactly = 0) { reschedule.execute(any(), any(), any()) }
        verify(exactly = 0) { cancel.execute(any()) }

        // Complete: dual-role subject matching the assigned instructor succeeds.
        val completeGet = mockk<GetAppointmentUseCase>()
        val complete = mockk<CompleteAppointmentUseCase>()
        every { completeGet.execute(AppointmentId(id)) } returns stored
        every { complete.execute(AppointmentId(id)) } just runs
        val dualForComplete =
            resource(get = completeGet, complete = complete, identity = identity(setOf("STUDENT", "INSTRUCTOR"), instructorId.toString()))
        assertEquals(204, dualForComplete.complete(id).status)
        verify(exactly = 1) { complete.execute(AppointmentId(id)) }
    }

    private fun resource(
        book: BookAppointmentUseCase = mockk(),
        list: ListAppointmentsUseCase = mockk(),
        reschedule: RescheduleAppointmentUseCase = mockk(),
        cancel: CancelAppointmentUseCase = mockk(),
        complete: CompleteAppointmentUseCase = mockk(),
        get: GetAppointmentUseCase = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = AppointmentResource(book, list, reschedule, cancel, complete, get, identity)

    private fun identity(
        roles: Set<String>,
        subject: String?,
    ): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns subject
            }
        return mockk {
            every { this@mockk.roles } returns roles
            every { principal } returns principalJwt
        }
    }

    private fun appointment(
        studentId: UUID,
        instructorId: UUID,
        start: Instant,
        end: Instant,
        id: AppointmentId = AppointmentId(UUID.fromString("00000000-0000-0000-0000-000000009510")),
        status: AppointmentStatus = AppointmentStatus.CONFIRMED,
    ) = Appointment(id, studentId, instructorId, null, start, end, "School gate", status)
}
