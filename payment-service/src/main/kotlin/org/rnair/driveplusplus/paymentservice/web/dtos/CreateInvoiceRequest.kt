package org.rnair.driveplusplus.paymentservice.web.dtos

import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CreateInvoiceRequest(
    val studentId: UUID,
    val enrollmentId: UUID?,
    val amount: BigDecimal,
    val dueDate: LocalDate,
) {
    fun positiveCents(): BigDecimal = MonetaryAmount.requirePositiveCents(amount)
}
