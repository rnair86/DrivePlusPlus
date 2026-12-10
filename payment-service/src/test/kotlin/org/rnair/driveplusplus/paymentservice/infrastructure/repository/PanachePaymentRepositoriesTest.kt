package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import io.quarkus.test.TestTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.models.PaymentId
import java.math.BigDecimal
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

@QuarkusTest
class PanachePaymentRepositoriesTest {
    @Inject
    lateinit var dataSource: DataSource

    @Test
    @TestTransaction
    fun sumsPaymentsForAnInvoice() {
        val invoices = PanacheInvoiceRepository()
        val payments = PanachePaymentRepository()
        val invoice = invoices.save(invoice(LocalDate.of(2026, 11, 5)))

        assertEquals(0, payments.sumPaidForInvoice(invoice.id).compareTo(BigDecimal.ZERO))

        payments.save(payment(invoice.id, BigDecimal("40.00")))
        payments.save(payment(invoice.id, BigDecimal("10.00")))

        assertEquals(0, payments.sumPaidForInvoice(invoice.id).compareTo(BigDecimal("50.00")))
    }

    @Test
    @TestTransaction
    fun marksOnlyPendingInvoicesDueBeforeTheGivenDate() {
        val invoices = PanacheInvoiceRepository()
        val asOf = LocalDate.of(2026, 10, 22)
        val overdue = invoices.save(invoice(LocalDate.of(2026, 10, 21)))
        val dueToday = invoices.save(invoice(asOf))
        val alreadyPaid = invoices.save(invoice(LocalDate.of(2026, 10, 21), InvoiceStatus.PAID))
        val future = invoices.save(invoice(LocalDate.of(2026, 10, 23)))

        val marked = invoices.markOverdue(asOf)
        invoices.getEntityManager().clear()

        assertEquals(listOf(overdue.id), marked.map { it.id })
        assertEquals(InvoiceStatus.OVERDUE, invoices.findByInvoiceId(overdue.id)?.status)
        assertEquals(InvoiceStatus.PENDING, invoices.findByInvoiceId(dueToday.id)?.status)
        assertEquals(InvoiceStatus.PAID, invoices.findByInvoiceId(alreadyPaid.id)?.status)
        assertEquals(InvoiceStatus.PENDING, invoices.findByInvoiceId(future.id)?.status)
    }

    @Test
    @TestTransaction
    fun dueRemindersSkipSentNonPendingAndFarFutureInvoices() {
        val invoices = PanacheInvoiceRepository()
        val due = invoices.save(invoice(LocalDate.now().plusDays(2)))
        invoices.save(invoice(LocalDate.now().plusDays(1)).copy(reminderSentAt = Instant.parse("2026-10-01T00:00:00Z")))
        invoices.save(invoice(LocalDate.now(), InvoiceStatus.OVERDUE))
        invoices.save(invoice(LocalDate.now().plusDays(10)))

        val dueIds = invoices.findDueReminders(3).map { it.id }

        assertEquals(listOf(due.id), dueIds)
    }

    @Test
    @TestTransaction
    fun preflightListsDuplicateEnrollmentsAndTheirPayments() {
        val invoices = PanacheInvoiceRepository()
        val payments = PanachePaymentRepository()
        invoices.getEntityManager().createNativeQuery("DROP INDEX IF EXISTS uq_invoices_enrollment_id").executeUpdate()
        val enrollmentId = UUID.randomUUID()
        val first = invoices.save(invoice(LocalDate.of(2026, 11, 5), enrollmentId = enrollmentId))
        val second = invoices.save(invoice(LocalDate.of(2026, 11, 6), enrollmentId = enrollmentId, status = InvoiceStatus.CANCELLED))
        val paid = payments.save(payment(first.id, BigDecimal("25.00")))
        invoices.save(invoice(LocalDate.of(2026, 11, 7)))
        invoices.save(invoice(LocalDate.of(2026, 11, 8)))
        invoices.save(invoice(LocalDate.of(2026, 11, 9), enrollmentId = UUID.randomUUID()))

        val report = invoices.duplicateEnrollmentPreflight().single { it.enrollmentId == enrollmentId }

        assertEquals(setOf(first.id, second.id), report.invoices.map { it.invoiceId }.toSet())
        assertEquals(InvoiceStatus.CANCELLED, report.invoices.single { it.invoiceId == second.id }.status)
        assertEquals(
            listOf(paid.id),
            report.invoices
                .single { it.invoiceId == first.id }
                .payments
                .map { it.paymentId },
        )
        assertEquals(
            0,
            BigDecimal("25.00").compareTo(
                report.invoices
                    .single { it.invoiceId == first.id }
                    .payments
                    .single()
                    .amount,
            ),
        )
        assertEquals(
            emptyList<PaymentId>(),
            report.invoices
                .single { it.invoiceId == second.id }
                .payments
                .map { it.paymentId },
        )
    }

    @Test
    @TestTransaction
    fun insertIfAbsentKeepsTheOriginalInvoiceIncludingACancelledOne() {
        val invoices = PanacheInvoiceRepository()
        val enrollmentId = UUID.randomUUID()
        val original =
            invoice(LocalDate.of(2026, 11, 5), enrollmentId = enrollmentId, status = InvoiceStatus.CANCELLED)
        assertEquals(true, invoices.insertIfAbsent(original))
        val replay =
            invoice(LocalDate.of(2026, 12, 1), enrollmentId = enrollmentId).copy(amount = BigDecimal("999.00"))

        assertEquals(false, invoices.insertIfAbsent(replay))
        invoices.getEntityManager().clear()

        val stored = invoices.findByInvoiceId(original.id)
        assertEquals(InvoiceStatus.CANCELLED, stored?.status)
        assertEquals(0, BigDecimal("100.00").compareTo(stored!!.amount))
        assertEquals(null, invoices.findByInvoiceId(replay.id))
    }

    @Test
    @TestTransaction
    fun repositoryRejectsNonpositiveAmountsBeforeWriting() {
        val invoices = PanacheInvoiceRepository()
        val payments = PanachePaymentRepository()
        val invoice = invoice(LocalDate.of(2026, 12, 20)).copy(amount = BigDecimal.ZERO)

        assertThrows<InvalidMonetaryAmountException> { invoices.save(invoice) }
        assertThrows<InvalidMonetaryAmountException> { invoices.insertIfAbsent(invoice.copy(amount = BigDecimal("-1.00"))) }
        assertThrows<InvalidMonetaryAmountException> { payments.save(payment(invoice.id, BigDecimal("0.001"))) }
        assertEquals(null, invoices.findByInvoiceId(invoice.id))
    }

    @Test
    @TestTransaction
    fun legacyZeroInvoiceStaysOutOfRemindersAndInThePreflight() {
        val invoices = PanacheInvoiceRepository()
        val entityManager = invoices.getEntityManager()
        entityManager.createNativeQuery("ALTER TABLE invoices DISABLE TRIGGER invoices_reject_nonpositive_amount").executeUpdate()
        entityManager.createNativeQuery("ALTER TABLE payments DISABLE TRIGGER payments_reject_nonpositive_amount").executeUpdate()
        val legacyId = UUID.randomUUID()
        val paymentId = UUID.randomUUID()
        val studentId = UUID.randomUUID()
        entityManager
            .createNativeQuery(
                "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (:id, :studentId, 0.00, :dueDate, 'PENDING')",
            ).setParameter("id", legacyId)
            .setParameter("studentId", studentId)
            .setParameter("dueDate", LocalDate.now().plusDays(1))
            .executeUpdate()
        entityManager
            .createNativeQuery(
                "INSERT INTO payments (id, invoice_id, amount, paid_at, method) VALUES (:id, :invoiceId, 0.00, TIMESTAMP '2026-10-22 12:00:00+00', 'CASH')",
            ).setParameter("id", paymentId)
            .setParameter("invoiceId", legacyId)
            .executeUpdate()
        entityManager.createNativeQuery("ALTER TABLE invoices ENABLE TRIGGER invoices_reject_nonpositive_amount").executeUpdate()
        entityManager.createNativeQuery("ALTER TABLE payments ENABLE TRIGGER payments_reject_nonpositive_amount").executeUpdate()

        assertEquals(false, invoices.findDueReminders(3).any { it.id.value == legacyId })

        invoices.updateStatus(InvoiceId(legacyId), InvoiceStatus.CANCELLED)
        entityManager.clear()
        val afterStatusChange = invoices.findByInvoiceId(InvoiceId(legacyId))
        assertEquals(InvoiceStatus.CANCELLED, afterStatusChange?.status)
        assertEquals(0, BigDecimal.ZERO.compareTo(afterStatusChange!!.amount))

        val reported = invoices.nonpositiveAmountPreflight()
        val invoiceReport = reported.single { it.id == legacyId }
        val paymentReport = reported.single { it.id == paymentId }
        assertEquals("invoice", invoiceReport.recordType)
        assertEquals("CANCELLED", invoiceReport.status)
        assertEquals("0.00", invoiceReport.amount)
        assertEquals("payment", paymentReport.recordType)
        assertEquals(legacyId, paymentReport.invoiceId)
        assertEquals("0.00", paymentReport.amount)
    }

    @Test
    @TestTransaction
    fun legacyNonFiniteAmountsStayOutOfOverdueNotices() {
        val invoices = PanacheInvoiceRepository()
        val entityManager = invoices.getEntityManager()
        entityManager.createNativeQuery("ALTER TABLE invoices DISABLE TRIGGER invoices_reject_nonpositive_amount").executeUpdate()
        val zeroId = UUID.randomUUID()
        val negativeId = UUID.randomUUID()
        val nanId = UUID.randomUUID()
        val studentId = UUID.randomUUID()
        val due = LocalDate.now().minusDays(2)
        entityManager
            .createNativeQuery(
                "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (:id, :studentId, 0.00, :dueDate, 'PENDING')",
            ).setParameter("id", zeroId)
            .setParameter("studentId", studentId)
            .setParameter("dueDate", due)
            .executeUpdate()
        entityManager
            .createNativeQuery(
                "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (:id, :studentId, -5.00, :dueDate, 'PENDING')",
            ).setParameter("id", negativeId)
            .setParameter("studentId", studentId)
            .setParameter("dueDate", due)
            .executeUpdate()
        entityManager
            .createNativeQuery(
                "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (:id, :studentId, 'NaN'::numeric, :dueDate, 'PENDING')",
            ).setParameter("id", nanId)
            .setParameter("studentId", studentId)
            .setParameter("dueDate", due)
            .executeUpdate()
        entityManager.createNativeQuery("ALTER TABLE invoices ENABLE TRIGGER invoices_reject_nonpositive_amount").executeUpdate()

        val marked = invoices.markOverdue(LocalDate.now()).map { it.id.value }
        assertEquals(false, zeroId in marked || negativeId in marked || nanId in marked)
        assertEquals(
            false,
            invoices.findDueReminders(3).any { it.id.value == zeroId || it.id.value == negativeId || it.id.value == nanId },
        )
        val stillPending =
            entityManager
                .createNativeQuery("SELECT count(*) FROM invoices WHERE (id = :zeroId OR id = :negativeId) AND status = 'PENDING'")
                .setParameter("zeroId", zeroId)
                .setParameter("negativeId", negativeId)
                .singleResult
        assertEquals(2L, (stillPending as Number).toLong())

        val reported = invoices.nonpositiveAmountPreflight().filter { it.id == zeroId || it.id == nanId }
        assertEquals(setOf("0.00", "NaN"), reported.map { it.amount }.toSet())
        val statuses =
            entityManager
                .createNativeQuery("SELECT amount::text FROM invoices WHERE id = :zeroId OR id = :nanId")
                .setParameter("zeroId", zeroId)
                .setParameter("nanId", nanId)
                .resultList
                .map { it.toString() }
                .toSet()
        assertEquals(setOf("0.00", "NaN"), statuses)
    }

    @Test
    fun databaseRejectsANewNonpositiveAmount() {
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection
                    .prepareStatement(
                        "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 0.00, DATE '2026-12-20', 'PENDING')",
                    ).use { statement ->
                        statement.setObject(1, UUID.randomUUID())
                        statement.setObject(2, UUID.randomUUID())
                        statement.executeUpdate()
                    }
                throw AssertionError("zero invoice was stored")
            } catch (e: SQLException) {
                assertTrue(e.message!!.contains("billing amount must be positive"), e.message)
            } finally {
                connection.rollback()
            }
        }
    }

    @Test
    fun databaseRejectsNonpositivePaymentWritesAndKeepsTheStoredAmount() {
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            val invoiceId = UUID.randomUUID()
            val paymentId = UUID.randomUUID()
            try {
                connection
                    .prepareStatement(
                        "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 25.00, DATE '2026-12-20', 'PENDING')",
                    ).use { statement ->
                        statement.setObject(1, invoiceId)
                        statement.setObject(2, UUID.randomUUID())
                        statement.executeUpdate()
                    }
                rejectAmount(
                    connection,
                    "INSERT INTO payments (id, invoice_id, amount, paid_at, method) VALUES (?, ?, 0.00, now(), 'CASH')",
                ) { statement ->
                    statement.setObject(1, UUID.randomUUID())
                    statement.setObject(2, invoiceId)
                }
                connection
                    .prepareStatement(
                        "INSERT INTO payments (id, invoice_id, amount, paid_at, method) VALUES (?, ?, 5.00, now(), 'CASH')",
                    ).use { statement ->
                        statement.setObject(1, paymentId)
                        statement.setObject(2, invoiceId)
                        statement.executeUpdate()
                    }
                rejectAmount(connection, "UPDATE payments SET amount = -1 WHERE id = ?") { statement ->
                    statement.setObject(1, paymentId)
                }
                rejectAmount(connection, "UPDATE invoices SET amount = 0 WHERE id = ?") { statement ->
                    statement.setObject(1, invoiceId)
                }
                connection.prepareStatement("UPDATE invoices SET status = 'CANCELLED' WHERE id = ?").use { statement ->
                    statement.setObject(1, invoiceId)
                    statement.executeUpdate()
                }
                assertEquals("25.00", text(connection, "SELECT amount::text FROM invoices WHERE id = ?", invoiceId))
                assertEquals("CANCELLED", text(connection, "SELECT status FROM invoices WHERE id = ?", invoiceId))
                assertEquals("5.00", text(connection, "SELECT amount::text FROM payments WHERE id = ?", paymentId))
            } finally {
                connection.rollback()
            }
        }
    }

    @Test
    fun databaseRejectsANanAmount() {
        dataSource.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection
                    .prepareStatement(
                        "INSERT INTO invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 'NaN'::numeric, DATE '2026-12-20', 'PENDING')",
                    ).use { statement ->
                        statement.setObject(1, UUID.randomUUID())
                        statement.setObject(2, UUID.randomUUID())
                        statement.executeUpdate()
                    }
                throw AssertionError("NaN invoice was stored")
            } catch (e: SQLException) {
                assertTrue(e.message!!.contains("billing amount must be positive"), e.message)
            } finally {
                connection.rollback()
            }
        }
    }

    private fun rejectAmount(
        connection: java.sql.Connection,
        sql: String,
        bind: (java.sql.PreparedStatement) -> Unit,
    ) {
        val savepoint = connection.setSavepoint()
        try {
            connection.prepareStatement(sql).use { statement ->
                bind(statement)
                statement.executeUpdate()
            }
            throw AssertionError("nonpositive amount was stored")
        } catch (e: SQLException) {
            assertTrue(e.message!!.contains("billing amount must be positive"), e.message)
            connection.rollback(savepoint)
        }
    }

    private fun text(
        connection: java.sql.Connection,
        sql: String,
        id: UUID,
    ): String =
        connection.prepareStatement(sql).use { statement ->
            statement.setObject(1, id)
            statement.executeQuery().use { result ->
                result.next()
                result.getString(1)
            }
        }

    private fun invoice(
        dueDate: LocalDate,
        status: InvoiceStatus = InvoiceStatus.PENDING,
        enrollmentId: UUID? = null,
    ) = Invoice(
        id = InvoiceId(UUID.randomUUID()),
        studentId = UUID.randomUUID(),
        enrollmentId = enrollmentId,
        amount = BigDecimal("100.00"),
        dueDate = dueDate,
        status = status,
    )

    private fun payment(
        invoiceId: InvoiceId,
        amount: BigDecimal,
    ) = Payment(
        id = PaymentId(UUID.randomUUID()),
        invoiceId = invoiceId,
        amount = amount,
        paidAt = Instant.parse("2026-10-22T12:00:00Z"),
        method = "CARD",
    )
}
