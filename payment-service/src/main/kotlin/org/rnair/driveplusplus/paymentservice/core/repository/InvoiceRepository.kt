package org.rnair.driveplusplus.paymentservice.core.repository

import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentReport
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceBalance
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import org.rnair.driveplusplus.paymentservice.core.models.NonpositiveBillingRecord
import java.time.LocalDate
import java.util.UUID

interface InvoiceRepository {
    fun save(invoice: Invoice): Invoice

    fun insertIfAbsent(invoice: Invoice): Boolean

    fun duplicateEnrollmentPreflight(): List<DuplicateEnrollmentReport>

    fun nonpositiveAmountPreflight(): List<NonpositiveBillingRecord>

    fun findByInvoiceId(id: InvoiceId): Invoice?

    fun findByIdForUpdate(id: InvoiceId): Invoice?

    /** Reads invoices and their paid totals in one statement, so status and balance always agree. */
    fun listBalancesByStudent(studentId: UUID): List<InvoiceBalance>

    fun listByStudent(studentId: UUID): List<Invoice>

    /** Marks the reminders this transaction claimed. A concurrent claim skips locked rows. */
    fun claimDueReminders(withinDays: Long): List<Invoice>

    /** Moves the invoices this transaction claimed to overdue and returns only those. */
    fun claimOverdue(asOf: LocalDate): List<Invoice>

    fun updateStatus(
        id: InvoiceId,
        status: InvoiceStatus,
    )
}
