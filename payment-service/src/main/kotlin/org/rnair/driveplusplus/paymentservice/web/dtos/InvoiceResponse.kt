package org.rnair.driveplusplus.paymentservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class InvoiceResponse(
    val id: UUID,
    val studentId: UUID,
    val enrollmentId: UUID?,
    val amount: BigDecimal,
    @field:Schema(required = true)
    val amountPaid: BigDecimal,
    @field:Schema(required = true)
    val balance: BigDecimal,
    val dueDate: LocalDate,
    val status: String,
    val reminderSentAt: Instant?,
)
