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
import org.rnair.driveplusplus.courseservice.application.usecase.EnrollStudent
import org.rnair.driveplusplus.courseservice.application.usecase.ListEnrollmentsForStudentUseCase
import org.rnair.driveplusplus.courseservice.application.usecase.WithdrawEnrollment
import org.rnair.driveplusplus.courseservice.core.exceptions.BatchAtCapacityException
import org.rnair.driveplusplus.courseservice.core.exceptions.EnrollmentNotFoundException
import org.rnair.driveplusplus.courseservice.core.models.BatchId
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
        val enroll = mockk<EnrollStudent>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008001")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008002")
        every { enroll.execute(any(), any()) } returns enrollment(studentId, BatchId(batchId))

        val response = resource(enroll = enroll).enroll(EnrollRequest(studentId, batchId))

        assertEquals(201, response.status)
        verify(exactly = 1) { enroll.execute(studentId, BatchId(batchId)) }
    }

    @Test
    fun propagatesCapacityConflict() {
        val enroll = mockk<EnrollStudent>()
        val batchId = UUID.randomUUID()
        every { enroll.execute(any(), any()) } throws BatchAtCapacityException(BatchId(batchId))

        assertThrows<BatchAtCapacityException> {
            resource(enroll = enroll).enroll(EnrollRequest(UUID.randomUUID(), batchId))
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
        val withdraw = mockk<WithdrawEnrollment>()
        val id = UUID.randomUUID()
        every { withdraw.execute(EnrollmentId(id)) } just runs

        assertEquals(204, resource(withdraw = withdraw).withdraw(id).status)
        verify(exactly = 1) { withdraw.execute(EnrollmentId(id)) }
    }

    @Test
    fun studentListsTheirOwnEnrollments() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008020")
        val list = mockk<ListEnrollmentsForStudentUseCase>()
        every { list.execute(any()) } returns listOf(enrollment(studentId, BatchId(UUID.randomUUID())))
        val api = resource(list = list, identity = identity(setOf("STUDENT"), studentId.toString()))

        assertEquals(studentId, api.list(studentId).single().studentId)
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun administratorEnrollsAndListsForAnyStudent() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-000000008022")
        val batchId = UUID.fromString("00000000-0000-0000-0000-000000008023")
        val enroll = mockk<EnrollStudent>()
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
    fun rejectedCallersNeverList() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000802a")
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
            val list = mockk<ListEnrollmentsForStudentUseCase>()
            every { list.execute(any()) } returns emptyList()
            val api = resource(list = list, identity = who)

            assertThrows<ForbiddenException> { api.list(studentId) }
            verify(exactly = 0) { list.execute(any()) }
        }
    }

    @Test
    fun onlyAdministratorsEnrollOrWithdraw() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000803a")
        val callers =
            listOf(
                identity(setOf("STUDENT"), studentId.toString()),
                identity(setOf("INSTRUCTOR"), studentId.toString()),
                identity(emptySet(), studentId.toString()),
            )

        callers.forEach { who ->
            val enroll = mockk<EnrollStudent>()
            val withdraw = mockk<WithdrawEnrollment>()
            val api = resource(enroll = enroll, withdraw = withdraw, identity = who)

            assertThrows<ForbiddenException> { api.enroll(EnrollRequest(studentId, UUID.randomUUID())) }
            assertThrows<ForbiddenException> { api.withdraw(UUID.randomUUID()) }
            verify(exactly = 0) { enroll.execute(any(), any()) }
            verify(exactly = 0) { withdraw.execute(any()) }
        }
    }

    @Test
    fun withdrawingAMissingEnrollmentReturnsNotFound() {
        val enrollmentId = UUID.randomUUID()
        val withdraw = mockk<WithdrawEnrollment>()
        every { withdraw.execute(EnrollmentId(enrollmentId)) } throws EnrollmentNotFoundException(EnrollmentId(enrollmentId))

        assertThrows<EnrollmentNotFoundException> { resource(withdraw = withdraw).withdraw(enrollmentId) }
    }

    private fun resource(
        enroll: EnrollStudent = mockk(),
        list: ListEnrollmentsForStudentUseCase = mockk(),
        withdraw: WithdrawEnrollment = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = EnrollmentResource(enroll, list, withdraw, identity)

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
