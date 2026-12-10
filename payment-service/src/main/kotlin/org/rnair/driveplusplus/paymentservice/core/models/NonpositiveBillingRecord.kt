package org.rnair.driveplusplus.paymentservice.core.models

import java.math.BigDecimal
import java.util.UUID

data class NonpositiveBillingRecord(
    val recordType: String,
    val id: UUID,
    val amount: BigDecimal,
    val enrollmentId: UUID?,
    val status: String?,
    val invoiceId: UUID?,
)
