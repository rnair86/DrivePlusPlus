package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentInvoice
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentPayment
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentReport
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import org.rnair.driveplusplus.paymentservice.core.models.NonpositiveBillingRecord
import org.rnair.driveplusplus.paymentservice.core.models.PaymentId
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository
import org.rnair.driveplusplus.paymentservice.infrastructure.entities.InvoiceJpaEntity
import org.rnair.driveplusplus.paymentservice.infrastructure.mappers.InvoiceMapper
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@ApplicationScoped
class PanacheInvoiceRepository :
    InvoiceRepository,
    PanacheRepositoryBase<InvoiceJpaEntity, UUID> {
    override fun save(invoice: Invoice): Invoice {
        val entity = InvoiceMapper.toEntity(invoice.copy(amount = MonetaryAmount.requirePositiveCents(invoice.amount)))
        val managed =
            if (findById(entity.id) == null) {
                persist(entity)
                entity
            } else {
                getEntityManager().merge(entity)
            }
        return InvoiceMapper.toDomain(managed)
    }

    override fun insertIfAbsent(invoice: Invoice): Boolean {
        val cents = MonetaryAmount.requirePositiveCents(invoice.amount)
        val inserted =
            getEntityManager()
                .createNativeQuery(
                    """
                    INSERT INTO invoices (id, student_id, enrollment_id, amount, due_date, status)
                    VALUES (:id, :studentId, :enrollmentId, :amount, :dueDate, :status)
                    ON CONFLICT (enrollment_id) WHERE enrollment_id IS NOT NULL DO NOTHING
                    """.trimIndent(),
                ).setParameter("id", invoice.id.value)
                .setParameter("studentId", invoice.studentId)
                .setParameter("enrollmentId", invoice.enrollmentId)
                .setParameter("amount", cents)
                .setParameter("dueDate", invoice.dueDate)
                .setParameter("status", invoice.status.name)
                .executeUpdate()
        return inserted == 1
    }

    override fun duplicateEnrollmentPreflight(): List<DuplicateEnrollmentReport> {
        val sql =
            checkNotNull(javaClass.classLoader.getResourceAsStream("db/preflight/duplicate-enrollment-invoices.sql"))
                .bufferedReader()
                .readText()

        @Suppress("UNCHECKED_CAST")
        val rows = getEntityManager().createNativeQuery(sql).resultList as List<Array<Any?>>
        val grouped = linkedMapOf<UUID, LinkedHashMap<UUID, MutableInvoice>>()
        rows.forEach { row ->
            val enrollmentId = row[0] as UUID
            val invoiceId = row[1] as UUID
            val invoices = grouped.getOrPut(enrollmentId) { linkedMapOf() }
            val invoice =
                invoices.getOrPut(invoiceId) {
                    MutableInvoice(
                        invoiceId = InvoiceId(invoiceId),
                        status = InvoiceStatus.valueOf(row[2] as String),
                        amount = row[3] as BigDecimal,
                    )
                }
            val paymentId = row[4] as UUID?
            if (paymentId != null) {
                invoice.payments += DuplicateEnrollmentPayment(PaymentId(paymentId), row[5] as BigDecimal)
            }
        }
        return grouped.map { (enrollmentId, invoices) ->
            DuplicateEnrollmentReport(
                enrollmentId,
                invoices.values.map { it.toReport() },
            )
        }
    }

    override fun nonpositiveAmountPreflight(): List<NonpositiveBillingRecord> {
        val sql =
            checkNotNull(javaClass.classLoader.getResourceAsStream("db/preflight/nonpositive-billing-amounts.sql"))
                .bufferedReader()
                .readText()

        @Suppress("UNCHECKED_CAST")
        val rows = getEntityManager().createNativeQuery(sql).resultList as List<Array<Any?>>
        return rows.map { row ->
            NonpositiveBillingRecord(
                recordType = row[0] as String,
                id = row[1] as UUID,
                amount = row[2] as String,
                enrollmentId = row[3] as UUID?,
                status = row[4] as String?,
                invoiceId = row[5] as UUID?,
            )
        }
    }

    override fun findByInvoiceId(id: InvoiceId) = findById(id.value)?.let(InvoiceMapper::toDomain)

    override fun findByIdForUpdate(id: InvoiceId): Invoice? =
        find("id", id.value)
            .withLock(LockModeType.PESSIMISTIC_WRITE)
            .firstResult()
            ?.let(InvoiceMapper::toDomain)

    override fun listByStudent(studentId: UUID) = find("studentId", studentId).list().map(InvoiceMapper::toDomain)

    override fun findDueReminders(withinDays: Long): List<Invoice> {
        val cutoff = LocalDate.now().plusDays(withinDays)
        return find(
            "dueDate <= ?1 and reminderSentAt is null and status = ?2 and amount > ?3 and amount <= ?4",
            cutoff,
            InvoiceStatus.PENDING,
            BigDecimal.ZERO,
            MonetaryAmount.largestPositive,
        ).list()
            .map(InvoiceMapper::toDomain)
    }

    override fun markReminderSent(id: InvoiceId) {
        update("reminderSentAt = ?1 where id = ?2", Instant.now(), id.value)
    }

    override fun markOverdue(asOf: LocalDate): List<Invoice> {
        val overdue =
            find(
                "dueDate < ?1 and status = ?2 and amount > ?3 and amount <= ?4",
                asOf,
                InvoiceStatus.PENDING,
                BigDecimal.ZERO,
                MonetaryAmount.largestPositive,
            ).list()
                .map(InvoiceMapper::toDomain)
        update(
            "status = ?1 where dueDate < ?2 and status = ?3 and amount > ?4 and amount <= ?5",
            InvoiceStatus.OVERDUE,
            asOf,
            InvoiceStatus.PENDING,
            BigDecimal.ZERO,
            MonetaryAmount.largestPositive,
        )
        return overdue
    }

    override fun updateStatus(
        id: InvoiceId,
        status: InvoiceStatus,
    ) {
        update("status = ?1 where id = ?2", status, id.value)
    }

    private data class MutableInvoice(
        val invoiceId: InvoiceId,
        val status: InvoiceStatus,
        val amount: BigDecimal,
        val payments: MutableList<DuplicateEnrollmentPayment> = mutableListOf(),
    ) {
        fun toReport() = DuplicateEnrollmentInvoice(invoiceId, status, amount, payments.toList())
    }
}
