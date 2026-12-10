package org.rnair.driveplusplus.paymentservice.web.api

import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.ListInvoicesForStudentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPaymentUseCase
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.web.dtos.CreateInvoiceRequest
import org.rnair.driveplusplus.paymentservice.web.dtos.InvoiceResponse
import org.rnair.driveplusplus.paymentservice.web.dtos.PaymentResponse
import org.rnair.driveplusplus.paymentservice.web.dtos.RecordPaymentRequest
import java.util.UUID

@Path("/api/v1/invoices")
class InvoiceResource(
    private val createInvoiceUseCase: CreateInvoiceUseCase,
    private val listInvoicesForStudentUseCase: ListInvoicesForStudentUseCase,
    private val cancelInvoiceUseCase: CancelInvoiceUseCase,
    private val recordPaymentUseCase: RecordPaymentUseCase,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun create(request: CreateInvoiceRequest): Response {
        requireAdmin()
        val invoice =
            createInvoiceUseCase.execute(
                request.studentId,
                request.enrollmentId,
                request.amount,
                request.dueDate,
            )
        return Response.status(201).entity(toResponse(invoice)).build()
    }

    @GET
    @RolesAllowed("ADMIN", "STUDENT")
    @RunOnVirtualThread
    fun list(
        @QueryParam("studentId") studentId: UUID,
    ): List<InvoiceResponse> {
        requireInvoiceReader(studentId)
        return listInvoicesForStudentUseCase.execute(studentId).map(::toResponse)
    }

    @DELETE
    @Path("/{id}")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun cancel(
        @PathParam("id") id: UUID,
    ): Response {
        requireAdmin()
        cancelInvoiceUseCase.execute(InvoiceId(id))
        return Response.noContent().build()
    }

    @POST
    @Path("/{id}/payments")
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    fun recordPayment(
        @PathParam("id") id: UUID,
        request: RecordPaymentRequest,
    ): Response {
        requireAdmin()
        val payment = recordPaymentUseCase.execute(InvoiceId(id), request.amount, request.method)
        return Response.status(201).entity(toResponse(payment)).build()
    }

    private fun requireAdmin() {
        if ("ADMIN" !in securityIdentity.roles) throw ForbiddenException()
    }

    // Compared as text against UUID.toString(). UUID.fromString also accepts uppercase and short groups.
    private fun requireInvoiceReader(studentId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        val canonical =
            subject?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()?.takeIf { it.toString() == raw }
            }
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles || canonical != studentId) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(invoice: Invoice) =
        InvoiceResponse(
            invoice.id.value,
            invoice.studentId,
            invoice.enrollmentId,
            invoice.amount,
            invoice.dueDate,
            invoice.status.name,
            invoice.reminderSentAt,
        )

    private fun toResponse(payment: Payment) =
        PaymentResponse(payment.id.value, payment.invoiceId.value, payment.amount, payment.paidAt, payment.method)
}
