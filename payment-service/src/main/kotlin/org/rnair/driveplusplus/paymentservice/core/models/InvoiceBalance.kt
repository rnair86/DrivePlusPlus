package org.rnair.driveplusplus.paymentservice.core.models

import java.math.BigDecimal

data class InvoiceBalance(
    val invoice: Invoice,
    val amountPaid: BigDecimal = BigDecimal("0.00"),
) {
    val balance: BigDecimal get() = invoice.amount.subtract(amountPaid)
}
