package org.rnair.driveplusplus.paymentservice.web.dtos

import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import java.math.BigDecimal

data class RecordPaymentRequest(
    val amount: BigDecimal,
    val method: String,
) {
    fun positiveCents(): BigDecimal = MonetaryAmount.requirePositiveCents(amount)
}
