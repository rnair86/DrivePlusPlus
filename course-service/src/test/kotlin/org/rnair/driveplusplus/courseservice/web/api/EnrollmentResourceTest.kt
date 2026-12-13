package org.rnair.driveplusplus.courseservice.web.api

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
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.GetEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.ListEnrollmentsForStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollmentUseCase
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchAtCapacityException
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchNotScheduledException
import org.rnair.driveplusplus.courseservice.core.exceptions.EnrollmentNotFoundException
import org.rnair.driveplusplus.courseservice.core.exceptions.InactiveCourseException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
import org.rnair.driveplusplus.courseservice.core.models.BatchStatus
import org.rnair.driveplusplus.courseservice.core.models.CourseId
import org.rnair.driveplusplus.courseservice.core.models.Enrollment
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentId
import org.rnair.driveplusplus.courseservice.core.models.EnrollmentStatus
import org.rnair.driveplusplus.courseservice.web.dtos.EnrollRequest
import java.security.Principal
import java.time.Instant
import java.util.UUID

class EnrollmentResourceTest {
    @Test
    fun enrollsStudentAndReturnsCreatedStatus() {
        val enroll = mockk<EnrollStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008001")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008002")
        every { enroll.execute(any(), any()) } returns enrollment(studentId, BatchId(batchId))

        val response = resource(enroll = enroll).enroll(EnrollRequest(studentId, batchId))

        assertEquals(201, response.status)
        verify(exactly = 1) { enroll.execute(studentId, BatchId(batchId)) }
    }

    @Test
    fun propagatesCapacityConflict() {
        val enroll = mockk<EnrollStudentUseCase>()
        val batchId = UUID.randomUUID()
        every { enroll.execute(any(), any()) } throws BatchAtCapacityException(BatchId(batchId))

        assertThrows<BatchAtCapacityException> {
            resource(enroll = enroll).enroll(EnrollRequest(UUID.randomUUID(), batchId))
        }
    }

    @Test
    fun studentAndAdministratorSeeTheSameInactiveCourseConflict() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008040")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008041")
        val courseId = CourseId(UUID.fromString("00000000-0000-0000-0000-000000008042"))
        val callers =
            listOf(
                identity(setOf("STUDENT"), studentId.toString()),
                identity(setOf("ADMIN"), UUID.randomUUID().toString()),
            )

        callers.forEach { who ->
            val enroll = mockk<EnrollStudentUseCase>()
            every { enroll.execute(any(), any()) } throws InactiveCourseException(courseId)
            val failure =
                assertThrows<InactiveCourseException> {
                    resource(enroll = enroll, identity = who).enroll(EnrollRequest(studentId, batchId))
                }
            assertEquals("Course is inactive: ${courseId.value}", failure.message)
        }
    }

    @Test
    fun studentAndAdministratorSeeTheSameClosedBatchConflict() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008043")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008044")
        val callers =
            listOf(
                identity(setOf("STUDENT"), studentId.toString()),
                identity(setOf("ADMIN"), UUID.randomUUID().toString()),
            )

        callers.forEach { who ->
            val enroll = mockk<EnrollStudentUseCase>()
            every { enroll.execute(any(), any()) } throws BatchNotScheduledException(BatchId(batchId), BatchStatus.CANCELLED)
            val failure =
                assertThrows<BatchNotScheduledException> {
                    resource(enroll = enroll, identity = who).enroll(EnrollRequest(studentId, batchId))
                }
            assertEquals("Batch is not scheduled: $batchId (CANCELLED)", failure.message)
        }
    }

    @Test
    fun listsEnrollmentsForStudent() {
        val list = mockk<ListEnrollmentsForStudentUseCase>()
        val studentId = UUID.randomUUID()
        every { list.execute(studentId) } returns listOf(enrollment(studentId, BatchId(UUID.randomUUID())))

        val result = resource(list = list).list(studentId)

        assertEquals(studentId, result.single().studentId)
        assertEquals("ACTIVE", result.single().status)
    }

    @Test
    fun withdrawsEnrollmentAndReturnsNoContent() {
        val withdraw = mockk<WithdrawEnrollmentUseCase>()
        val get = mockk<GetEnrollmentUseCase>()
        val id = UUID.randomUUID()
        every { get.execute(EnrollmentId(id)) } returns enrollment(UUID.randomUUID(), BatchId(UUID.randomUUID()))
        every { withdraw.execute(EnrollmentId(id)) } just runs

        val response = resource(get = get, withdraw = withdraw).withdraw(id)

        assertEquals(204, response.status)
        verify(exactly = 1) { withdraw.execute(EnrollmentId(id)) }
    }

    @Test
    fun studentEnrollsAndListsOnlyTheirOwnEnrollments() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008020")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008021")
        val enroll = mockk<EnrollStudentUseCase>()
        val list = mockk<ListEnrollmentsForStudentUseCase>()
        every { enroll.execute(any(), any()) } returns enrollment(studentId, BatchId(batchId))
        every { list.execute(any()) } returns listOf(enrollment(studentId, BatchId(batchId)))
        val api = resource(enroll = enroll, list = list, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertEquals(201, api.enroll(EnrollRequest(studentId, batchId)).status)
        assertEquals(studentId, api.list(studentId).single().studentId)
        verify(exactly = 1) { enroll.execute(studentId, BatchId(batchId)) }
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun administratorEnrollsAndListsForAnyStudent() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008022")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008023")
        val enroll = mockk<EnrollStudentUseCase>()
        val list = mockk<ListEnrollmentsForStudentUseCase>()
        every { enroll.execute(any(), any()) } returns enrollment(studentId, BatchId(batchId))
        every { list.execute(any()) } returns emptyList()
        val api = resource(enroll = enroll, list = list)

        assertEquals(201, api.enroll(EnrollRequest(studentId, batchId)).status)
        assertEquals(0, api.list(studentId).size)
        verify(exactly = 1) { enroll.execute(studentId, BatchId(batchId)) }
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun rejectedCallersNeverEnrollOrList() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000802a")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008025")
        val otherId = UUID.fromString("00000000-0000-0000-0000-000000008026")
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
                identity(setOf("STUDENT"), "not-a-uuid"),
                identity(setOf("STUDENT"), studentId.toString().uppercase()),
                identity(setOf("STUDENT"), studentId.toString().removePrefix("0")),
                nonJwt,
            )

        callers.forEach { who ->
            val enroll = mockk<EnrollStudentUseCase>()
            val list = mockk<ListEnrollmentsForStudentUseCase>()
            every { enroll.execute(any(), any()) } returns enrollment(studentId, BatchId(batchId))
            every { list.execute(any()) } returns emptyList()
            val api = resource(enroll = enroll, list = list, identity = who)

            assertThrows<ForbiddenException> { api.enroll(EnrollRequest(studentId, batchId)) }
            assertThrows<ForbiddenException> { api.list(studentId) }
            verify(exactly = 0) { enroll.execute(any(), any()) }
            verify(exactly = 0) { list.execute(any()) }
        }
    }

    @Test
    fun studentWithdrawsOnlyTheirOwnEnrollment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008030")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-000000008031")
        val stored = enrollment(studentId, BatchId(UUID.randomUUID())).copy(id = EnrollmentId(enrollmentId))
        val get = mockk<GetEnrollmentUseCase>()
        val withdraw = mockk<WithdrawEnrollmentUseCase>()
        every { get.execute(EnrollmentId(enrollmentId)) } returns stored
        every { withdraw.execute(EnrollmentId(enrollmentId)) } just runs
        val api =
            resource(get = get, withdraw = withdraw, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertEquals(204, api.withdraw(enrollmentId).status)
        verify(exactly = 1) { withdraw.execute(EnrollmentId(enrollmentId)) }
    }

    @Test
    fun administratorWithdrawsAnyEnrollment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008032")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-000000008033")
        val stored = enrollment(studentId, BatchId(UUID.randomUUID())).copy(id = EnrollmentId(enrollmentId))
        val get = mockk<GetEnrollmentUseCase>()
        val withdraw = mockk<WithdrawEnrollmentUseCase>()
        every { get.execute(EnrollmentId(enrollmentId)) } returns stored
        every { withdraw.execute(EnrollmentId(enrollmentId)) } just runs

        assertEquals(204, resource(get = get, withdraw = withdraw).withdraw(enrollmentId).status)
        verify(exactly = 1) { withdraw.execute(EnrollmentId(enrollmentId)) }
    }

    @Test
    fun rejectedCallersNeverWithdraw() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000803a")
        val otherId = UUID.fromString("00000000-0000-0000-0000-000000008035")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-000000008036")
        val stored = enrollment(studentId, BatchId(UUID.randomUUID())).copy(id = EnrollmentId(enrollmentId))
        val callers =
            listOf(
                identity(setOf("STUDENT"), otherId.toString()),
                identity(setOf("INSTRUCTOR"), studentId.toString()),
                identity(setOf("INSTRUCTOR", "STUDENT"), studentId.toString()),
                identity(emptySet(), studentId.toString()),
                identity(setOf("STUDENT"), studentId.toString().uppercase()),
            )

        callers.forEach { who ->
            val get = mockk<GetEnrollmentUseCase>()
            val withdraw = mockk<WithdrawEnrollmentUseCase>()
            every { get.execute(EnrollmentId(enrollmentId)) } returns stored
            every { withdraw.execute(EnrollmentId(enrollmentId)) } just runs
            val api = resource(get = get, withdraw = withdraw, identity = who)

            assertThrows<ForbiddenException> { api.withdraw(enrollmentId) }
            verify(exactly = 0) { withdraw.execute(any()) }
        }
    }

    @Test
    fun withdrawingAMissingEnrollmentReturnsNotFound() {
        val enrollmentId = UUID.randomUUID()
        val get = mockk<GetEnrollmentUseCase>()
        val withdraw = mockk<WithdrawEnrollmentUseCase>()
        every { get.execute(EnrollmentId(enrollmentId)) } throws EnrollmentNotFoundException(EnrollmentId(enrollmentId))
        val api = resource(get = get, withdraw = withdraw)

        assertThrows<EnrollmentNotFoundException> { api.withdraw(enrollmentId) }
        verify(exactly = 0) { withdraw.execute(any()) }
    }

    @Test
    fun studentWithdrawingAMissingEnrollmentGetsForbidden() {
        val enrollmentId = UUID.randomUUID()
        val get = mockk<GetEnrollmentUseCase>()
        val withdraw = mockk<WithdrawEnrollmentUseCase>()
        every { get.execute(EnrollmentId(enrollmentId)) } throws EnrollmentNotFoundException(EnrollmentId(enrollmentId))
        val studentId = UUID.randomUUID()
        val api = resource(get = get, withdraw = withdraw, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertThrows<ForbiddenException> { api.withdraw(enrollmentId) }
        verify(exactly = 0) { withdraw.execute(any()) }
    }

    private fun resource(
        enroll: EnrollStudentUseCase = mockk(),
        list: ListEnrollmentsForStudentUseCase = mockk(),
        get: GetEnrollmentUseCase = mockk(),
        withdraw: WithdrawEnrollmentUseCase = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = EnrollmentResource(enroll, list, get, withdraw, identity)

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

    private fun enrollment(
        studentId: UUID,
        batchId: BatchId,
    ) = Enrollment(
        id = EnrollmentId(UUID.fromString("00000000-0000-0000-0000-000000008010")),
        studentId = studentId,
        batchId = batchId,
        enrolledAt = Instant.parse("2026-10-20T12:00:00Z"),
        status = EnrollmentStatus.ACTIVE,
    )
}
