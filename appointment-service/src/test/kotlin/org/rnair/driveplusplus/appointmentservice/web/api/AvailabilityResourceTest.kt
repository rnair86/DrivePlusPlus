package org.rnair.driveplusplus.appointmentservice.web.api

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.quarkus.security.identity.SecurityIdentity
import jakarta.ws.rs.ForbiddenException
import org.eclipse.microprofile.jwt.JsonWebToken
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.appointmentservice.application.usecase.DefineAvailabilityUseCase
import org.rnair.driveplusplus.appointmentservice.application.usecase.GetAvailableSlotsUseCase
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlot
import org.rnair.driveplusplus.appointmentservice.core.models.AvailabilitySlotId
import org.rnair.driveplusplus.appointmentservice.web.dtos.DefineAvailabilityRequest
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID

class AvailabilityResourceTest {
    @Test
    fun definesSlotAndReturnsCreatedStatus() {
        val define = mockk<DefineAvailabilityUseCase>()
        val instructorId = UUID.fromString("00000000-0000-0000-0000-000000009401")
        val request = DefineAvailabilityRequest(instructorId, DayOfWeek.WEDNESDAY, LocalTime.of(9, 0), LocalTime.of(12, 0))
        every { define.execute(any(), any(), any(), any()) } returns
            AvailabilitySlot(
                AvailabilitySlotId(UUID.randomUUID()),
                instructorId,
                DayOfWeek.WEDNESDAY,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
            )

        val response = resource(define = define).define(request)

        assertEquals(201, response.status)
        verify(exactly = 1) { define.execute(instructorId, DayOfWeek.WEDNESDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)) }
    }

    @Test
    fun listsSlotsForInstructor() {
        val list = mockk<GetAvailableSlotsUseCase>()
        val instructorId = UUID.randomUUID()
        every { list.execute(instructorId) } returns
            listOf(
                AvailabilitySlot(
                    AvailabilitySlotId(UUID.randomUUID()),
                    instructorId,
                    DayOfWeek.FRIDAY,
                    LocalTime.of(13, 0),
                    LocalTime.of(15, 0),
                ),
            )

        val result = resource(list = list).list(instructorId)

        assertEquals("FRIDAY", result.single().dayOfWeek)
        assertEquals(instructorId, result.single().instructorId)
    }

    @Test
    fun instructorDefinesOnlyOwnAvailability() {
        val instructorId = UUID.fromString("00000000-0000-0000-0000-0000000094a1")
        val otherId = UUID.fromString("00000000-0000-0000-0000-0000000094a2")
        val define = mockk<DefineAvailabilityUseCase>()
        every { define.execute(any(), any(), any(), any()) } returns
            AvailabilitySlot(
                AvailabilitySlotId(UUID.randomUUID()),
                instructorId,
                DayOfWeek.MONDAY,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
            )
        val own = resource(define = define, identity = identity(setOf("INSTRUCTOR"), instructorId.toString()))

        assertEquals(
            201,
            own.define(DefineAvailabilityRequest(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0))).status,
        )
        verify(exactly = 1) { define.execute(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)) }

        listOf(
            identity(setOf("INSTRUCTOR"), otherId.toString()),
            identity(setOf("INSTRUCTOR"), instructorId.toString().uppercase()),
            identity(setOf("STUDENT"), instructorId.toString()),
            identity(emptySet(), instructorId.toString()),
        ).forEach { who ->
            val rejectedDefine = mockk<DefineAvailabilityUseCase>()
            every { rejectedDefine.execute(any(), any(), any(), any()) } returns
                AvailabilitySlot(
                    AvailabilitySlotId(UUID.randomUUID()),
                    instructorId,
                    DayOfWeek.MONDAY,
                    LocalTime.of(9, 0),
                    LocalTime.of(12, 0),
                )
            assertThrows<ForbiddenException> {
                resource(define = rejectedDefine, identity = who)
                    .define(DefineAvailabilityRequest(instructorId, DayOfWeek.MONDAY, LocalTime.of(9, 0), LocalTime.of(12, 0)))
            }
            verify(exactly = 0) { rejectedDefine.execute(any(), any(), any(), any()) }
        }
    }

    private fun resource(
        define: DefineAvailabilityUseCase = mockk(),
        list: GetAvailableSlotsUseCase = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = AvailabilityResource(define, list, identity)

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
}
