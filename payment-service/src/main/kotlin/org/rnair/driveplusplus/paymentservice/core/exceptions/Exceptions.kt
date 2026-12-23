package org.rnair.driveplusplus.paymentservice.core.exceptions

import com.rnair.drivingplusplus.commons.error.ConflictException
import com.rnair.drivingplusplus.commons.error.NotFoundException
import com.rnair.drivingplusplus.commons.error.ValidationException
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import java.util.UUID

class InvoiceNotFoundException(
    id: InvoiceId,
) : NotFoundException("Invoice not found: ${id.value}", "urn:dpp:invoice-not-found")

class InvoiceAlreadyPaidException(
    id: InvoiceId,
) : ConflictException("Invoice already paid: ${id.value}", "urn:dpp:invoice-already-paid")

class InvoiceCancelledException(
    id: InvoiceId,
) : ConflictException("Invoice is cancelled: ${id.value}", "urn:dpp:invoice-cancelled")

class InvoiceHasPaymentsException(
    id: InvoiceId,
) : ConflictException("Invoice has recorded payments: ${id.value}", "urn:dpp:invoice-has-payments")

class OverpaymentException(
    id: InvoiceId,
) : ValidationException("Payment exceeds remaining balance for invoice ${id.value}", "urn:dpp:overpayment")

class DuplicateEnrollmentInvoiceException(
    enrollmentId: UUID,
) : ConflictException("Invoice already exists for enrollment $enrollmentId", "urn:dpp:duplicate-enrollment-invoice")

class IdempotencyConflictException(
    key: UUID,
) : ConflictException("Idempotency key $key was already used for a different payment", "urn:dpp:idempotency-conflict")

class InvalidMonetaryAmountException(
    message: String,
) : ValidationException(message, "urn:dpp:invalid-monetary-amount")
