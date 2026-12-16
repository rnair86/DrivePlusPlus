package org.rnair.driveplusplus.testservice.web.api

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
import org.rnair.driveplusplus.testservice.application.usecase.CancelTestUseCase
import org.rnair.driveplusplus.testservice.application.usecase.GetTestScheduleUseCase
import org.rnair.driveplusplus.testservice.application.usecase.ListTestsForStudentUseCase
import org.rnair.driveplusplus.testservice.application.usecase.RecordTestResultUseCase
import org.rnair.driveplusplus.testservice.application.usecase.RescheduleTestUseCase
import org.rnair.driveplusplus.testservice.application.usecase.ScheduleTestUseCase
import org.rnair.driveplusplus.testservice.core.exceptions.TestAlreadyCompletedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestInstructorNotAssignedException
import org.rnair.driveplusplus.testservice.core.exceptions.TestPendingResultException
import org.rnair.driveplusplus.testservice.core.exceptions.TestScheduleNotFoundException
import org.rnair.driveplusplus.testservice.core.models.TestResult
import org.rnair.driveplusplus.testservice.core.models.TestSchedule
import org.rnair.driveplusplus.testservice.core.models.TestScheduleId
import org.rnair.driveplusplus.testservice.core.models.TestScheduleStatus
import org.rnair.driveplusplus.testservice.core.models.TestType
import org.rnair.driveplusplus.testservice.web.dtos.RecordTestResultRequest
import org.rnair.driveplusplus.testservice.web.dtos.RescheduleTestRequest
import org.rnair.driveplusplus.testservice.web.dtos.ScheduleTestRequest
import java.time.Instant
import java.util.UUID

class TestResourceTest {
    @Test
    fun schedulesTestAndReturnsCreatedStatus() {
        val schedule = mockk<ScheduleTestUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000a201")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a202")
        val scheduledAt = Instant.parse("2026-11-20T15:00:00Z")
        val request = ScheduleTestRequest(studentId, TestType.MOCK_THEORY, scheduledAt, "Room 2", examinerId)
        every { schedule.execute(any(), any(), any(), any(), any()) } returns
            test(studentId, examinerId, scheduledAt)

        val response = resource(schedule = schedule).schedule(request)

        assertEquals(201, response.status)
        verify(exactly = 1) {
            schedule.execute(studentId, TestType.MOCK_THEORY, scheduledAt, "Room 2", examinerId)
        }
    }

    @Test
    fun aNonAdminCannotScheduleATest() {
        val schedule = mockk<ScheduleTestUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000a231")
        val request = ScheduleTestRequest(studentId, TestType.MOCK_THEORY, Instant.parse("2026-11-20T15:00:00Z"), "Room 2", null)
        every { schedule.execute(any(), any(), any(), any(), any()) } returns
            test(studentId, null, Instant.parse("2026-11-20T15:00:00Z"))

        listOf(
            identity(setOf("STUDENT"), studentId.toString()),
            identity(setOf("INSTRUCTOR"), UUID.randomUUID().toString()),
            identity(emptySet(), studentId.toString()),
        ).forEach { who ->
            assertThrows<ForbiddenException> { resource(schedule = schedule, identity = who).schedule(request) }
        }

        verify(exactly = 0) { schedule.execute(any(), any(), any(), any(), any()) }
    }

    @Test
    fun listsTestsForStudent() {
        val list = mockk<ListTestsForStudentUseCase>()
        val studentId = UUID.randomUUID()
        every { list.execute(studentId) } returns
            listOf(test(studentId, null, Instant.parse("2026-11-20T15:00:00Z")))

        val result = resource(list = list).list(studentId)

        assertEquals(studentId, result.single().studentId)
        assertEquals("MOCK_THEORY", result.single().testType)
        assertEquals("SCHEDULED", result.single().status)
    }

    @Test
    fun reschedulesTest() {
        val reschedule = mockk<RescheduleTestUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a210")
        val newTime = Instant.parse("2026-11-21T15:00:00Z")
        every { reschedule.execute(any(), any()) } returns
            test(UUID.randomUUID(), null, newTime, TestScheduleId(id), TestScheduleStatus.RESCHEDULED)

        val response = resource(reschedule = reschedule).reschedule(id, RescheduleTestRequest(newTime))

        assertEquals(newTime, response.scheduledAt)
        assertEquals("RESCHEDULED", response.status)
        verify(exactly = 1) { reschedule.execute(TestScheduleId(id), newTime) }
    }

    @Test
    fun aNonAdminCannotRescheduleOrCancelATest() {
        val reschedule = mockk<RescheduleTestUseCase>()
        val cancel = mockk<CancelTestUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a240")
        val whenAt = Instant.parse("2026-11-21T15:00:00Z")
        every { reschedule.execute(any(), any()) } returns test(UUID.randomUUID(), null, whenAt, TestScheduleId(id))
        every { cancel.execute(any()) } just runs
        listOf(
            identity(setOf("STUDENT"), UUID.randomUUID().toString()),
            identity(setOf("INSTRUCTOR"), UUID.randomUUID().toString()),
            identity(emptySet(), UUID.randomUUID().toString()),
        ).forEach { who ->
            assertThrows<ForbiddenException> {
                resource(reschedule = reschedule, identity = who).reschedule(id, RescheduleTestRequest(whenAt))
            }
            assertThrows<ForbiddenException> { resource(cancel = cancel, identity = who).cancel(id) }
        }

        verify(exactly = 0) { reschedule.execute(any(), any()) }
        verify(exactly = 0) { cancel.execute(any()) }
    }

    @Test
    fun aStudentListsOnlyTheirOwnTests() {
        val list = mockk<ListTestsForStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000a251")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000a252")
        every { list.execute(any()) } returns emptyList()
        val api = resource(list = list, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertEquals(emptyList<Any>(), api.list(studentId))
        assertThrows<ForbiddenException> { api.list(otherId) }
        assertThrows<ForbiddenException> {
            resource(list = list, identity = identity(setOf("STUDENT"), studentId.toString().uppercase())).list(studentId)
        }
        assertThrows<ForbiddenException> {
            resource(list = list, identity = identity(setOf("INSTRUCTOR"), studentId.toString())).list(studentId)
        }

        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun propagatesCompletedConflict() {
        val reschedule = mockk<RescheduleTestUseCase>()
        val id = UUID.randomUUID()
        every { reschedule.execute(any(), any()) } throws TestAlreadyCompletedException(TestScheduleId(id))

        assertThrows<TestAlreadyCompletedException> {
            resource(reschedule = reschedule).reschedule(id, RescheduleTestRequest(Instant.parse("2026-11-21T15:00:00Z")))
        }
    }

    @Test
    fun cancelsTestAndReturnsNoContent() {
        val cancel = mockk<CancelTestUseCase>()
        val id = UUID.randomUUID()
        every { cancel.execute(TestScheduleId(id)) } just runs

        val response = resource(cancel = cancel).cancel(id)

        assertEquals(204, response.status)
    }

    @Test
    fun recordsResultAndReturnsNoContent() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.randomUUID()
        val adminSubject = UUID.randomUUID().toString()
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))
        every { record.execute(TestScheduleId(id), TestResult.PASS, "Clean run", null) } just runs

        val response =
            resource(record = record, get = get, identity = identity(setOf("ADMIN"), adminSubject))
                .recordResult(id, RecordTestResultRequest(TestResult.PASS, "Clean run"))

        assertEquals(204, response.status)
        verify(exactly = 1) { record.execute(TestScheduleId(id), TestResult.PASS, "Clean run", null) }
    }

    @Test
    fun aPendingResultIsRejectedBeforeRecording() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.randomUUID()
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))

        assertThrows<TestPendingResultException> {
            resource(record = record, get = get).recordResult(id, RecordTestResultRequest(TestResult.PENDING, null))
        }
        verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
    }

    @Test
    fun anInstructorPendingResultIsDeniedBeforeValidation() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a311")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a312")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000a313")
        val request = RecordTestResultRequest(TestResult.PENDING, null)
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), examinerId, Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))

        // Wrong assignee: hiding/assignment (403) wins over pending validation (422).
        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), otherId.toString()))
                .recordResult(id, request)
        }

        // Missing test: hidden (403) for a non-admin instructor, never 422.
        every { get.execute(TestScheduleId(id)) } throws TestScheduleNotFoundException(TestScheduleId(id))
        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), examinerId.toString()))
                .recordResult(id, request)
        }

        verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
    }

    @Test
    fun recordsAFailingResultAndReturnsNoContent() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.randomUUID()
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), UUID.randomUUID(), Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))
        every { record.execute(TestScheduleId(id), TestResult.FAIL, null, null) } just runs

        val response = resource(record = record, get = get).recordResult(id, RecordTestResultRequest(TestResult.FAIL, null))

        assertEquals(204, response.status)
        verify(exactly = 1) { record.execute(TestScheduleId(id), TestResult.FAIL, null, null) }
    }

    @Test
    fun onlyAnAdminOrTheAssignedExaminerCanRecordAResult() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a261")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a262")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000a263")
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000a264")
        val stored = test(studentId, examinerId, Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))
        val request = RecordTestResultRequest(TestResult.PASS, "Clean run")
        every { get.execute(TestScheduleId(id)) } returns stored
        every { record.execute(any(), any(), any(), any()) } just runs
        val adminSubject = UUID.randomUUID().toString()

        assertEquals(
            204,
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), examinerId.toString()))
                .recordResult(id, request)
                .status,
        )
        assertEquals(
            204,
            resource(record = record, get = get, identity = identity(setOf("ADMIN"), adminSubject))
                .recordResult(id, request)
                .status,
        )
        listOf(
            identity(setOf("INSTRUCTOR"), otherId.toString()),
            identity(setOf("STUDENT"), studentId.toString()),
            identity(setOf("INSTRUCTOR"), examinerId.toString().uppercase()),
        ).forEach { who ->
            assertThrows<ForbiddenException> { resource(record = record, get = get, identity = who).recordResult(id, request) }
        }
        every { get.execute(TestScheduleId(id)) } returns stored.copy(examinerOrInstructorId = null)
        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), examinerId.toString()))
                .recordResult(id, request)
        }
        assertEquals(
            204,
            resource(record = record, get = get, identity = identity(setOf("ADMIN"), adminSubject))
                .recordResult(id, request)
                .status,
        )

        verify(exactly = 1) { record.execute(TestScheduleId(id), TestResult.PASS, "Clean run", examinerId) }
        verify(exactly = 2) { record.execute(TestScheduleId(id), TestResult.PASS, "Clean run", null) }
    }

    @Test
    fun aCallerWhoIsNotAnInstructorIsDeniedBeforeTheScheduleIsLoaded() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a281")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a282")
        val request = RecordTestResultRequest(TestResult.FAIL, null)

        listOf(
            identity(setOf("STUDENT"), examinerId.toString()),
            identity(emptySet(), examinerId.toString()),
        ).forEach { who ->
            assertThrows<ForbiddenException> {
                resource(record = record, get = get, identity = who).recordResult(id, request)
            }
        }

        verify(exactly = 0) { get.execute(any()) }
        verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
    }

    @Test
    fun aMissingTestIsNotFoundForAnAdminAndHiddenFromAnyoneElse() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a271")
        val request = RecordTestResultRequest(TestResult.FAIL, null)
        every { get.execute(TestScheduleId(id)) } throws TestScheduleNotFoundException(TestScheduleId(id))

        assertThrows<TestScheduleNotFoundException> {
            resource(record = record, get = get, identity = identity(setOf("ADMIN"), UUID.randomUUID().toString()))
                .recordResult(id, request)
        }
        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), UUID.randomUUID().toString()))
                .recordResult(id, request)
        }

        verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
    }

    @Test
    fun aLockedRowRejectionIsForbiddenAndAMissingLockedRowStaysHiddenFromInstructors() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a291")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a292")
        val request = RecordTestResultRequest(TestResult.PASS, null)
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), examinerId, Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))
        every { record.execute(any(), any(), any(), any()) } throws TestInstructorNotAssignedException(TestScheduleId(id))

        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), examinerId.toString()))
                .recordResult(id, request)
        }

        every { record.execute(any(), any(), any(), any()) } throws TestScheduleNotFoundException(TestScheduleId(id))
        assertThrows<TestScheduleNotFoundException> {
            resource(record = record, get = get, identity = identity(setOf("ADMIN"), examinerId.toString()))
                .recordResult(id, request)
        }
        assertThrows<ForbiddenException> {
            resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), examinerId.toString()))
                .recordResult(id, request)
        }
    }

    @Test
    fun anInstructorWithoutACanonicalSubjectIsDeniedBeforeRecording() {
        val record = mockk<RecordTestResultUseCase>()
        val get = mockk<GetTestScheduleUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000a301")
        val examinerId = UUID.fromString("00000000-0000-0000-0000-00000000a302")
        val request = RecordTestResultRequest(TestResult.PASS, null)
        every { get.execute(TestScheduleId(id)) } returns
            test(UUID.randomUUID(), examinerId, Instant.parse("2026-11-20T15:00:00Z"), TestScheduleId(id))

        listOf(null, examinerId.toString().uppercase()).forEach { subject ->
            assertThrows<ForbiddenException> {
                resource(record = record, get = get, identity = identity(setOf("INSTRUCTOR"), subject))
                    .recordResult(id, request)
            }
        }

        verify(exactly = 0) { record.execute(any(), any(), any(), any()) }
    }

    private fun resource(
        schedule: ScheduleTestUseCase = mockk(),
        list: ListTestsForStudentUseCase = mockk(),
        reschedule: RescheduleTestUseCase = mockk(),
        cancel: CancelTestUseCase = mockk(),
        record: RecordTestResultUseCase = mockk(),
        get: GetTestScheduleUseCase = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = TestResource(schedule, list, reschedule, cancel, record, get, identity)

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

    private fun test(
        studentId: UUID,
        examinerId: UUID?,
        scheduledAt: Instant,
        id: TestScheduleId = TestScheduleId(UUID.fromString("00000000-0000-0000-0000-00000000a210")),
        status: TestScheduleStatus = TestScheduleStatus.SCHEDULED,
    ) = TestSchedule(
        id = id,
        studentId = studentId,
        testType = TestType.MOCK_THEORY,
        scheduledAt = scheduledAt,
        location = "Room 2",
        examinerOrInstructorId = examinerId,
        status = status,
    )
}
