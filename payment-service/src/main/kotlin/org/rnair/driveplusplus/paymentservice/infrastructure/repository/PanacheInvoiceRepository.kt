package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import jakarta.persistence.LockModeType
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentInvoice
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentPayment
import org.rnair.driveplusplus.paymentservice.core.models.DuplicateEnrollmentReport
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceBalance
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

    override fun listBalancesByStudent(studentId: UUID): List<InvoiceBalance> =
        getEntityManager()
            .createQuery(
                """
                SELECT i, SUM(p.amount) FROM InvoiceJpaEntity i
                LEFT JOIN PaymentJpaEntity p ON p.invoiceId = i.id
                WHERE i.studentId = :studentId
                GROUP BY i
                """.trimIndent(),
                Array<Any?>::class.java,
            ).setParameter("studentId", studentId)
            .resultList
            .map { row ->
                val invoice = InvoiceMapper.toDomain(row[0] as InvoiceJpaEntity)
                (row[1] as BigDecimal?)?.let { InvoiceBalance(invoice, it) } ?: InvoiceBalance(invoice)
            }

    override fun listByStudent(studentId: UUID) = find("studentId", studentId).list().map(InvoiceMapper::toDomain)

    override fun claimDueReminders(withinDays: Long): List<Invoice> =
        claim(
            """
            UPDATE invoices AS invoice
            SET reminder_sent_at = clock_timestamp()
            FROM (
                SELECT id FROM invoices
                WHERE due_date <= :cutoff
                  AND reminder_sent_at IS NULL
                  AND status = 'PENDING'
                  AND amount > 0
                  AND amount <= :maxAmount
                ORDER BY id
                FOR UPDATE SKIP LOCKED
            ) AS claimed
            WHERE invoice.id = claimed.id
            RETURNING invoice.id, invoice.student_id, invoice.enrollment_id, invoice.amount,
                      invoice.due_date, invoice.status, invoice.reminder_sent_at
            """.trimIndent(),
            mapOf("cutoff" to LocalDate.now().plusDays(withinDays)),
        )

    override fun claimOverdue(asOf: LocalDate): List<Invoice> =
        claim(
            """
            UPDATE invoices AS invoice
            SET status = 'OVERDUE'
            FROM (
                SELECT id FROM invoices
                WHERE due_date < :cutoff
                  AND reminder_sent_at IS NOT NULL
                  AND status = 'PENDING'
                  AND amount > 0
                  AND amount <= :maxAmount
                ORDER BY id
                FOR UPDATE SKIP LOCKED
            ) AS claimed
            WHERE invoice.id = claimed.id
            RETURNING invoice.id, invoice.student_id, invoice.enrollment_id, invoice.amount,
                      invoice.due_date, invoice.status, invoice.reminder_sent_at
            """.trimIndent(),
            mapOf("cutoff" to asOf),
        )

    private fun claim(
        sql: String,
        parameters: Map<String, Any>,
    ): List<Invoice> {
        val entityManager = getEntityManager()
        entityManager.flush()
        val query = entityManager.createNativeQuery(sql).setParameter("maxAmount", MonetaryAmount.largestPositive)
        parameters.forEach { (name, value) -> query.setParameter(name, value) }

        @Suppress("UNCHECKED_CAST")
        val rows = query.resultList as List<Array<Any?>>
        entityManager.clear()
        return rows.map { row ->
            Invoice(
                id = InvoiceId(row[0] as UUID),
                studentId = row[1] as UUID,
                enrollmentId = row[2] as UUID?,
                amount = row[3] as BigDecimal,
                dueDate = localDate(row[4]),
                status = InvoiceStatus.valueOf(row[5] as String),
                reminderSentAt = instant(row[6]),
            )
        }
    }

    override fun updateStatus(
        id: InvoiceId,
        status: InvoiceStatus,
    ) {
        update("status = ?1 where id = ?2", status, id.value)
    }

    private fun localDate(value: Any?): LocalDate =
        when (value) {
            is LocalDate -> value
            is java.sql.Date -> value.toLocalDate()
            else -> error("Unexpected date ${value?.javaClass?.name}")
        }

    private fun instant(value: Any?): Instant? =
        when (value) {
            null -> null
            is Instant -> value
            is java.sql.Timestamp -> value.toInstant()
            is java.time.OffsetDateTime -> value.toInstant()
            else -> error("Unexpected timestamp ${value.javaClass.name}")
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
