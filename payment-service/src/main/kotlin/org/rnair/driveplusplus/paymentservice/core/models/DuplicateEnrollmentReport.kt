package org.rnair.driveplusplus.paymentservice.core.models

import java.math.BigDecimal
import java.util.UUID

data class DuplicateEnrollmentPayment(
    val paymentId: PaymentId,
    val amount: BigDecimal,
)

data class DuplicateEnrollmentInvoice(
    val invoiceId: InvoiceId,
    val status: InvoiceStatus,
    val amount: BigDecimal,
    val payments: List<DuplicateEnrollmentPayment>,
)

data class DuplicateEnrollmentReport(
    val enrollmentId: UUID,
    val invoices: List<DuplicateEnrollmentInvoice>,
)
