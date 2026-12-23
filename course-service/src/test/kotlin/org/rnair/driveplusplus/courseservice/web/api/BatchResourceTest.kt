package org.rnair.driveplusplus.courseservice.web.api

import com.rnair.drivingplusplus.commons.paging.PageRequest
import com.rnair.drivingplusplus.commons.paging.PageResult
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
import org.rnair.driveplusplus.courseservice.application.usecase.CancelSession
import org.rnair.driveplusplus.courseservice.application.usecase.CreateClassBatch
import org.rnair.driveplusplus.courseservice.application.usecase.GetBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListBatchesUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListSessionsForBatchUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.RescheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.ScheduleSession
import org.rnair.driveplusplus.courseservice.application.usecase.seats
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.ClassBatch
import org.rnair.driveplusplus.courseservice.core.models.ClassSession
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.SessionId
import org.rnair.driveplusplus.courseservice.core.models.SessionStatus
import org.rnair.driveplusplus.courseservice.web.dtos.BatchResponse
import org.rnair.driveplusplus.courseservice.web.dtos.CreateBatchRequest
import org.rnair.driveplusplus.courseservice.web.dtos.RescheduleSessionRequest
import org.rnair.driveplusplus.courseservice.web.dtos.ScheduleSessionRequest
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class BatchResourceTest {
    @Test
    fun createsBatchAndReturnsCreatedStatus() {
        val create = mockk<CreateClassBatch>()
        val courseId = UUID.fromString("00000000-0000-0000-0000-000000007001")
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000007002")
        val request =
            CreateBatchRequest(courseId, instructorId, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 11), 8)
        every { create.execute(any(), any(), any(), any(), any()) } returns batch(CourseId(courseId), instructorId)

        val response = resource(create = create).create(request)

        assertEquals(201, response.status)
        assertEquals(8, (response.entity as BatchResponse).seatsLeft)
        verify(exactly = 1) {
            create.execute(CourseId(courseId), instructorId, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 11), 8)
        }
    }

    @Test
    fun listsBatchesWithDefaultPageWhenNotProvided() {
        val list = mockk<ListBatchesUseCase>()
        every { list.execute(null, null, null, PageRequest(0, 20)) } returns PageResult(emptyList(), 0, 20, 0)

        val result = resource(list = list).list(null, null, null, null, null)

        assertEquals(0, result.page)
        assertEquals(20, result.size)
    }

    @Test
    fun listsBatchesWithFilters() {
        val list = mockk<ListBatchesUseCase>()
        val courseId = UUID.randomUUID()
        val instructorId = UUID.randomUUID()
        val stored = batch(CourseId(courseId), instructorId)
        every { list.execute(CourseId(courseId), instructorId, BatchStatus.IN_PROGRESS, PageRequest(1, 10)) } returns
            PageResult(listOf(stored.seats(0)), 1, 10, 1)

        val result = resource(list = list).list(courseId, instructorId, BatchStatus.IN_PROGRESS, 1, 10)

        assertEquals(stored.id.value, result.items.single().id)
        assertEquals("SCHEDULED", result.items.single().status)
    }

    @Test
    fun schedulesSessionAndReturnsCreatedStatus() {
        val schedule = mockk<ScheduleSession>()
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000007010")
        val request = ScheduleSessionRequest(LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        every { schedule.execute(any(), any(), any(), any(), any()) } returns session(BatchId(batchId))

        val response = resource(schedule = schedule).schedule(batchId, request)

        assertEquals(201, response.status)
        verify(exactly = 1) {
            schedule.execute(BatchId(batchId), LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        }
    }

    @Test
    fun listsSessionsForBatch() {
        val listSessions = mockk<ListSessionsForBatchUseCase>()
        val batchId = UUID.randomUUID()
        every { listSessions.execute(BatchId(batchId)) } returns listOf(session(BatchId(batchId)))

        val result = resource(listSessions = listSessions).listSessions(batchId)

        assertEquals("Room 1", result.single().location)
        assertEquals("PLANNED", result.single().status)
    }

    @Test
    fun reschedulesSession() {
        val reschedule = mockk<RescheduleSession>()
        val batchId = UUID.randomUUID()
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000007020")
        val updated = session(BatchId(batchId), SessionId(sessionId)).copy(sessionDate = LocalDate.of(2026, 11, 10))
        every { reschedule.execute(any(), any(), any(), any(), any()) } returns updated

        val response =
            resource(reschedule = reschedule).reschedule(
                batchId,
                sessionId,
                RescheduleSessionRequest(LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0)),
            )

        assertEquals(LocalDate.of(2026, 11, 10), response.sessionDate)
        verify(exactly = 1) {
            reschedule.execute(
                BatchId(batchId),
                SessionId(sessionId),
                LocalDate.of(2026, 11, 10),
                LocalTime.of(13, 0),
                LocalTime.of(15, 0),
            )
        }
    }

    @Test
    fun cancelsSessionAndReturnsNoContent() {
        val cancel = mockk<CancelSession>()
        val batchId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        every { cancel.execute(BatchId(batchId), SessionId(sessionId)) } just runs

        val response = resource(cancel = cancel).cancel(batchId, sessionId)

        assertEquals(204, response.status)
        verify(exactly = 1) { cancel.execute(BatchId(batchId), SessionId(sessionId)) }
    }

    @Test
    fun onlyAnAdministratorCanMutateBatchesAndSessions() {
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000007030")
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000007031")
        val createRequest =
            CreateBatchRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                LocalDate.of(2026, 11, 2),
                LocalDate.of(2026, 12, 11),
                8,
            )
        val scheduleRequest = ScheduleSessionRequest(LocalDate.of(2026, 11, 3), LocalTime.of(9, 0), LocalTime.of(11, 0), "Room 1")
        val rescheduleRequest =
            RescheduleSessionRequest(LocalDate.of(2026, 11, 10), LocalTime.of(13, 0), LocalTime.of(15, 0))
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val create = mockk<CreateClassBatch>()
            val schedule = mockk<ScheduleSession>()
            val reschedule = mockk<RescheduleSession>()
            val cancel = mockk<CancelSession>()
            every { create.execute(any(), any(), any(), any(), any()) } returns
                batch(CourseId(createRequest.courseId), createRequest.instructorId)
            every { schedule.execute(any(), any(), any(), any(), any()) } returns session(BatchId(batchId))
            every { reschedule.execute(any(), any(), any(), any(), any()) } returns session(BatchId(batchId), SessionId(sessionId))
            every { cancel.execute(any(), any()) } just runs
            val api =
                resource(create = create, schedule = schedule, reschedule = reschedule, cancel = cancel, identity = identity(roles))

            assertThrows<ForbiddenException> { api.create(createRequest) }
            assertThrows<ForbiddenException> { api.schedule(batchId, scheduleRequest) }
            assertThrows<ForbiddenException> { api.reschedule(batchId, sessionId, rescheduleRequest) }
            assertThrows<ForbiddenException> { api.cancel(batchId, sessionId) }
            verify(exactly = 0) { create.execute(any(), any(), any(), any(), any()) }
            verify(exactly = 0) { schedule.execute(any(), any(), any(), any(), any()) }
            verify(exactly = 0) { reschedule.execute(any(), any(), any(), any(), any()) }
            verify(exactly = 0) { cancel.execute(any(), any()) }
        }
    }

    private fun resource(
        create: CreateClassBatch = mockk(),
        list: ListBatchesUseCase = mockk(),
        get: GetBatchUseCase = mockk(),
        listSessions: ListSessionsForBatchUseCase = mockk(),
        schedule: ScheduleSession = mockk(),
        reschedule: RescheduleSession = mockk(),
        cancel: CancelSession = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN")),
    ) = BatchResource(create, list, get, listSessions, schedule, reschedule, cancel, identity)

    private fun identity(roles: Set<String>): SecurityIdentity {
        val principalJwt =
            mockk<JsonWebToken> {
                every { this@mockk.subject } returns UUID.randomUUID().toString()
            }
        return mockk {
            every { this@mockk.roles } returns roles
            every { principal } returns principalJwt
        }
    }

    private fun batch(
        courseId: CourseId,
        instructorId: UUID,
    ) = ClassBatch(
        id = BatchId(UUID.fromString("00000000-0000-0000-0000-000000007010")),
        courseId = courseId,
        instructorId = instructorId,
        startDate = LocalDate.of(2026, 11, 2),
        endDate = LocalDate.of(2026, 12, 11),
        capacity = 8,
    )

    private fun session(
        batchId: BatchId,
        id: SessionId = SessionId(UUID.fromString("00000000-0000-0000-0000-000000007020")),
    ) = ClassSession(
        id = id,
        batchId = batchId,
        sessionDate = LocalDate.of(2026, 11, 3),
        startTime = LocalTime.of(9, 0),
        endTime = LocalTime.of(11, 0),
        location = "Room 1",
        status = SessionStatus.PLANNED,
    )
}
