package org.rnair.driveplusplus.paymentservice.web.api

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
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.ListInvoicesForStudentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPaymentUseCase
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceAlreadyPaidException
import org.rnair.driveplusplus.paymentservice.core.exceptions.OverpaymentException
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.models.PaymentId
import org.rnair.driveplusplus.paymentservice.web.dtos.CreateInvoiceRequest
import org.rnair.driveplusplus.paymentservice.web.dtos.RecordPaymentRequest
import java.math.BigDecimal
import java.security.Principal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

class InvoiceResourceTest {
    @Test
    fun createsInvoiceAndReturnsCreatedStatus() {
        val create = mockk<CreateInvoiceUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b201")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-00000000b202")
        val dueDate = LocalDate.of(2026, 11, 5)
        every { create.execute(any(), any(), any(), any()) } returns invoice(studentId, enrollmentId, dueDate)

        val response =
            resource(create = create).create(CreateInvoiceRequest(studentId, enrollmentId, BigDecimal("150.00"), dueDate))

        assertEquals(201, response.status)
        verify(exactly = 1) { create.execute(studentId, enrollmentId, BigDecimal("150.00"), dueDate) }
    }

    @Test
    fun listsInvoicesForStudent() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.randomUUID()
        every { list.execute(studentId) } returns listOf(invoice(studentId, null, LocalDate.of(2026, 11, 5)))

        val result = resource(list = list).list(studentId)

        assertEquals(studentId, result.single().studentId)
        assertEquals("PENDING", result.single().status)
    }

    @Test
    fun cancelsInvoiceAndReturnsNoContent() {
        val cancel = mockk<CancelInvoiceUseCase>()
        val id = UUID.randomUUID()
        every { cancel.execute(InvoiceId(id)) } just runs

        val response = resource(cancel = cancel).cancel(id)

        assertEquals(204, response.status)
    }

    @Test
    fun recordsPaymentAndReturnsCreatedStatus() {
        val record = mockk<RecordPaymentUseCase>()
        val id = UUID.fromString("00000000-0000-0000-0000-00000000b210")
        every { record.execute(any(), any(), any()) } returns
            Payment(PaymentId(UUID.randomUUID()), InvoiceId(id), BigDecimal("25.00"), Instant.parse("2026-10-22T12:00:00Z"), "CARD")

        val response = resource(record = record).recordPayment(id, RecordPaymentRequest(BigDecimal("25.00"), "CARD"))

        assertEquals(201, response.status)
        verify(exactly = 1) { record.execute(InvoiceId(id), BigDecimal("25.00"), "CARD") }
    }

    @Test
    fun studentListsOnlyTheirOwnInvoices() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b220")
        every { list.execute(studentId) } returns listOf(invoice(studentId, null, LocalDate.of(2026, 11, 5)))

        val result = resource(list = list, identity = identity(setOf("STUDENT"), studentId.toString())).list(studentId)

        assertEquals(studentId, result.single().studentId)
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun administratorListsInvoicesForAnyStudent() {
        val list = mockk<ListInvoicesForStudentUseCase>()
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b221")
        every { list.execute(studentId) } returns emptyList()

        val result =
            resource(list = list, identity = identity(setOf("ADMIN"), UUID.randomUUID().toString())).list(studentId)

        assertEquals(0, result.size)
        verify(exactly = 1) { list.execute(studentId) }
    }

    @Test
    fun rejectedReadersNeverReachTheListUseCase() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b222")
        val otherId = UUID.fromString("00000000-0000-0000-0000-00000000b223")
        val uppercase = identity(setOf("STUDENT"), studentId.toString().uppercase())
        val shortSegment = identity(setOf("STUDENT"), studentId.toString().removePrefix("0"))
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
                uppercase,
                shortSegment,
                nonJwt,
            )

        callers.forEach { who ->
            val list = mockk<ListInvoicesForStudentUseCase>()
            every { list.execute(any()) } returns emptyList()
            assertThrows<ForbiddenException> { resource(list = list, identity = who).list(studentId) }
            verify(exactly = 0) { list.execute(any()) }
        }
    }

    @Test
    fun onlyAnAdministratorCanCreateCancelOrRecordPayment() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b224")
        val invoiceId = UUID.fromString("00000000-0000-0000-0000-00000000b225")
        val dueDate = LocalDate.of(2026, 11, 5)
        val createRequest = CreateInvoiceRequest(studentId, null, BigDecimal("150.00"), dueDate)
        val paymentRequest = RecordPaymentRequest(BigDecimal("25.00"), "CARD")
        listOf(setOf("STUDENT"), setOf("INSTRUCTOR"), emptySet()).forEach { roles ->
            val create = mockk<CreateInvoiceUseCase>()
            val cancel = mockk<CancelInvoiceUseCase>()
            val record = mockk<RecordPaymentUseCase>()
            every { create.execute(any(), any(), any(), any()) } returns invoice(studentId, null, dueDate)
            every { cancel.execute(any()) } just runs
            every { record.execute(any(), any(), any()) } returns
                Payment(
                    PaymentId(UUID.randomUUID()),
                    InvoiceId(invoiceId),
                    BigDecimal("25.00"),
                    Instant.parse("2026-10-22T12:00:00Z"),
                    "CARD",
                )
            val api = resource(create = create, cancel = cancel, record = record, identity = identity(roles, studentId.toString()))

            assertThrows<ForbiddenException> { api.create(createRequest) }
            assertThrows<ForbiddenException> { api.cancel(invoiceId) }
            assertThrows<ForbiddenException> { api.recordPayment(invoiceId, paymentRequest) }
            verify(exactly = 0) { create.execute(any(), any(), any(), any()) }
            verify(exactly = 0) { cancel.execute(any()) }
            verify(exactly = 0) { record.execute(any(), any(), any()) }
        }
    }

    @Test
    fun propagatesPaidAndOverpaymentConflicts() {
        val record = mockk<RecordPaymentUseCase>()
        val cancel = mockk<CancelInvoiceUseCase>()
        val id = UUID.randomUUID()
        every { record.execute(any(), any(), any()) } throws OverpaymentException(InvoiceId(id))
        every { cancel.execute(any()) } throws InvoiceAlreadyPaidException(InvoiceId(id))

        val resource = resource(cancel = cancel, record = record)
        assertThrows<OverpaymentException> { resource.recordPayment(id, RecordPaymentRequest(BigDecimal.TEN, "CASH")) }
        assertThrows<InvoiceAlreadyPaidException> { resource.cancel(id) }
    }

    private fun resource(
        create: CreateInvoiceUseCase = mockk(),
        list: ListInvoicesForStudentUseCase = mockk(),
        cancel: CancelInvoiceUseCase = mockk(),
        record: RecordPaymentUseCase = mockk(),
        identity: SecurityIdentity = identity(setOf("ADMIN"), UUID.randomUUID().toString()),
    ) = InvoiceResource(create, list, cancel, record, identity)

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

    private fun invoice(
        studentId: UUID,
        enrollmentId: UUID?,
        dueDate: LocalDate,
    ) = Invoice(
        id = InvoiceId(UUID.fromString("00000000-0000-0000-0000-00000000b210")),
        studentId = studentId,
        enrollmentId = enrollmentId,
        amount = BigDecimal("150.00"),
        dueDate = dueDate,
    )
}
