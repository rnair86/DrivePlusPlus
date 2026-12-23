package org.rnair.driveplusplus.paymentservice.web.api

import com.rnair.drivingplusplus.commons.error.ProblemDetail
import io.quarkus.security.identity.SecurityIdentity
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.annotation.security.RolesAllowed
import jakarta.ws.rs.DELETE
import jakarta.ws.rs.ForbiddenException
import jakarta.ws.rs.GET
import jakarta.ws.rs.HeaderParam
import jakarta.ws.rs.POST
import jakarta.ws.rs.Path
import jakarta.ws.rs.PathParam
import jakarta.ws.rs.QueryParam
import jakarta.ws.rs.core.MediaType
import jakarta.ws.rs.core.Response
import org.eclipse.microprofile.jwt.JsonWebToken
import org.eclipse.microprofile.openapi.annotations.media.Content
import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse
import org.eclipse.microprofile.openapi.annotations.responses.APIResponses
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.ListInvoicesForStudentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPayment
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceBalance
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.web.dtos.CreateInvoiceRequest
import org.rnair.driveplusplus.paymentservice.web.dtos.InvoiceResponse
import org.rnair.driveplusplus.paymentservice.web.dtos.PaymentResponse
import org.rnair.driveplusplus.paymentservice.web.dtos.RecordPaymentRequest
import java.util.UUID

@Path("/api/v1/invoices")
class InvoiceResource(
    private val createInvoiceUseCase: CreateInvoice,
    private val listInvoicesForStudentUseCase: ListInvoicesForStudentUseCase,
    private val cancelInvoiceUseCase: CancelInvoice,
    private val recordPaymentUseCase: RecordPayment,
    private val securityIdentity: SecurityIdentity,
) {
    @POST
    @RolesAllowed("ADMIN")
    @RunOnVirtualThread
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Invoice created",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = InvoiceResponse::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Invoice already exists for enrollment",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Invalid monetary amount",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun create(request: CreateInvoiceRequest): Response {
        requireAdmin()
        val invoice =
            createInvoiceUseCase.execute(
                request.studentId,
                request.enrollmentId,
                request.positiveCents(),
                request.dueDate,
            )
        return Response.status(201).entity(toResponse(InvoiceBalance(invoice))).build()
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
    @APIResponses(
        value = [
            APIResponse(responseCode = "204", description = "Invoice cancelled"),
            APIResponse(
                responseCode = "404",
                description = "Invoice not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Invoice already paid, already cancelled, or has recorded payments",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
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
    @APIResponses(
        value = [
            APIResponse(
                responseCode = "201",
                description = "Payment recorded",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = PaymentResponse::class))],
            ),
            APIResponse(
                responseCode = "404",
                description = "Invoice not found",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "409",
                description = "Invoice is cancelled or already paid, or the idempotency key was used for a different payment",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
            APIResponse(
                responseCode = "422",
                description = "Overpayment or invalid monetary amount",
                content = [Content(mediaType = MediaType.APPLICATION_JSON, schema = Schema(implementation = ProblemDetail::class))],
            ),
        ],
    )
    fun recordPayment(
        @PathParam("id") id: UUID,
        request: RecordPaymentRequest,
        @Parameter(required = false)
        @HeaderParam("Idempotency-Key") idempotencyKey: UUID?,
    ): Response {
        requireAdmin()
        val payment = recordPaymentUseCase.execute(InvoiceId(id), request.positiveCents(), request.method, idempotencyKey)
        return Response.status(201).entity(toResponse(payment)).build()
    }

    private fun requireAdmin() {
        if ("ADMIN" !in securityIdentity.roles) throw ForbiddenException()
    }

    // Match the raw subject to UUID.toString(). Parsing would also accept uppercase and short groups.
    private fun requireInvoiceReader(studentId: UUID) {
        if ("ADMIN" in securityIdentity.roles) return
        val subject = (securityIdentity.principal as? JsonWebToken)?.subject
        if ("STUDENT" !in securityIdentity.roles || "INSTRUCTOR" in securityIdentity.roles || subject != studentId.toString()) {
            throw ForbiddenException()
        }
    }

    private fun toResponse(balance: InvoiceBalance) =
        with(balance.invoice) {
            InvoiceResponse(
                id.value,
                studentId,
                enrollmentId,
                amount,
                balance.amountPaid,
                balance.balance,
                dueDate,
                status.name,
                reminderSentAt,
            )
        }

    private fun toResponse(payment: Payment) =
        PaymentResponse(payment.id.value, payment.invoiceId.value, payment.amount, payment.paidAt, payment.method)
}
