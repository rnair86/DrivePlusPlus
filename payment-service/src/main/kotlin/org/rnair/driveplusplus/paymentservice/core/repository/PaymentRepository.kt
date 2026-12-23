package org.rnair.driveplusplus.paymentservice.core.repository

import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import java.math.BigDecimal
import java.util.UUID

interface PaymentRepository {
    fun save(payment: Payment): Payment

    /** Returns false, storing nothing, when another payment already holds the idempotency key. */
    fun insertIfAbsent(payment: Payment): Boolean

    fun findByIdempotencyKey(key: UUID): Payment?

    fun sumPaidForInvoice(invoiceId: InvoiceId): BigDecimal

    /** Invoices with no payments are absent from the result. */
    fun sumPaidByInvoiceIds(invoiceIds: List<InvoiceId>): Map<InvoiceId, BigDecimal>

    fun existsForInvoice(invoiceId: InvoiceId): Boolean
}
