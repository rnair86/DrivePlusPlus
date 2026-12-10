package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import io.agroal.api.AgroalDataSource
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollmentUseCase
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import java.math.BigDecimal
import java.sql.Date
import java.time.LocalDate
import java.util.UUID

@QuarkusTest
class EnrollmentInvoiceUniquenessTest {
    @Inject
    lateinit var dataSource: AgroalDataSource

    @Inject
    lateinit var generate: GenerateInvoiceOnEnrollmentUseCase

    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun migrationRefusesUnresolvedDuplicatesAndKeepsBillingHistory() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.0").migrate()
            val enrollmentId = UUID.randomUUID()
            val first = UUID.randomUUID()
            val second = UUID.randomUUID()
            val paymentId = UUID.randomUUID()
            insertInvoice(schema, first, enrollmentId, "PENDING")
            insertInvoice(schema, second, enrollmentId, "CANCELLED")
            insertPayment(schema, paymentId, first)

            assertThrows<FlywayException> { flyway(schema, null).migrate() }

            assertEquals(2, countInvoices(schema, enrollmentId))
            assertEquals(1, countPayments(schema, paymentId))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun migrationKeepsAnExistingInvoiceAndAllowsOnlyOneEnrollmentInvoice() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.0").migrate()
            val enrollmentId = UUID.randomUUID()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, enrollmentId, "PENDING")

            flyway(schema, null).migrate()

            assertEquals(1, countInvoices(schema, enrollmentId))
            assertThrows<java.sql.SQLException> { insertInvoice(schema, UUID.randomUUID(), enrollmentId, "PENDING") }
            insertInvoice(schema, UUID.randomUUID(), null, "PENDING")
            insertInvoice(schema, UUID.randomUUID(), null, "PENDING")
            assertEquals(2, countNullEnrollmentInvoices(schema))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun migrationSucceedsAfterReconciliationAndPreservesTheEnrollmentLink() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val enrollmentId = UUID.randomUUID()
            val keeper = UUID.randomUUID()
            val retired = UUID.randomUUID()
            val paymentId = UUID.randomUUID()
            insertInvoice(schema, keeper, enrollmentId, "PENDING")
            insertInvoice(schema, retired, enrollmentId, "CANCELLED")
            insertPayment(schema, paymentId, keeper)

            reconcile(schema)

            assertEquals(enrollmentId, enrollmentLink(schema, retired))
            assertEquals(null, invoiceEnrollment(schema, retired))
            assertEquals(enrollmentId, invoiceEnrollment(schema, keeper))
            assertEquals(1, countPayments(schema, paymentId))

            flyway(schema, null).migrate()

            assertEquals(enrollmentId, enrollmentLink(schema, retired))
            assertEquals(1, countPayments(schema, paymentId))
            assertThrows<java.sql.SQLException> { insertInvoice(schema, UUID.randomUUID(), enrollmentId, "PENDING") }
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun reconciliationCancelsARetiredPendingInvoice() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val enrollmentId = UUID.randomUUID()
            val keeper = UUID.fromString("00000000-0000-0000-0000-00000000a001")
            val retired = UUID.fromString("00000000-0000-0000-0000-00000000a002")
            insertInvoice(schema, keeper, enrollmentId, "PENDING")
            insertInvoice(schema, retired, enrollmentId, "PENDING")

            reconcile(schema)

            assertEquals("PENDING", invoiceStatus(schema, keeper))
            assertEquals(enrollmentId, invoiceEnrollment(schema, keeper))
            assertEquals("CANCELLED", invoiceStatus(schema, retired))
            assertEquals(null, invoiceEnrollment(schema, retired))
            assertEquals(enrollmentId, enrollmentLink(schema, retired))
            assertEquals(0, countRemindable(schema, retired))
            assertEquals(0, countOverdue(schema, retired))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun reconciliationKeepsTheLiveInvoiceWhenTheLowerIdIsCancelled() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val enrollmentId = UUID.randomUUID()
            val cancelled = UUID.fromString("00000000-0000-0000-0000-00000000b001")
            val pending = UUID.fromString("00000000-0000-0000-0000-00000000b002")
            insertInvoice(schema, cancelled, enrollmentId, "CANCELLED")
            insertInvoice(schema, pending, enrollmentId, "PENDING")

            reconcile(schema)

            assertEquals(enrollmentId, invoiceEnrollment(schema, pending))
            assertEquals("PENDING", invoiceStatus(schema, pending))
            assertEquals(null, invoiceEnrollment(schema, cancelled))
            assertEquals(enrollmentId, enrollmentLink(schema, cancelled))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun paidInvoiceWithNoPaymentsStaysUnresolved() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val enrollmentId = UUID.randomUUID()
            val paid = UUID.randomUUID()
            val pending = UUID.randomUUID()
            insertInvoice(schema, paid, enrollmentId, "PAID")
            insertInvoice(schema, pending, enrollmentId, "PENDING")

            reconcile(schema)

            assertEquals(enrollmentId, invoiceEnrollment(schema, paid))
            assertEquals(enrollmentId, invoiceEnrollment(schema, pending))
            assertThrows<FlywayException> { flyway(schema, null).migrate() }
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun clearingAnEnrollmentLinkWithoutAnAuditRowIsRejected() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, UUID.randomUUID(), "PENDING")

            assertThrows<java.sql.SQLException> {
                dataSource.connection.use { connection ->
                    connection.prepareStatement("UPDATE $schema.invoices SET enrollment_id = NULL WHERE id = ?").use { statement ->
                        statement.setObject(1, invoiceId)
                        statement.executeUpdate()
                    }
                }
            }
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun rePointingAnEnrollmentLinkWithoutAnAuditRowIsRejected() {
        val schema = schemaName()
        try {
            flyway(schema, null).migrate()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, UUID.randomUUID(), "PENDING")

            assertThrows<java.sql.SQLException> {
                dataSource.connection.use { connection ->
                    connection.prepareStatement("UPDATE $schema.invoices SET enrollment_id = ? WHERE id = ?").use { statement ->
                        statement.setObject(1, UUID.randomUUID())
                        statement.setObject(2, invoiceId)
                        statement.executeUpdate()
                    }
                }
            }
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun deletingAnEnrollmentInvoiceWithoutAnAuditRowIsRejected() {
        val schema = schemaName()
        try {
            flyway(schema, null).migrate()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, UUID.randomUUID(), "PENDING")

            assertThrows<java.sql.SQLException> {
                dataSource.connection.use { connection ->
                    connection.prepareStatement("DELETE FROM $schema.invoices WHERE id = ?").use { statement ->
                        statement.setObject(1, invoiceId)
                        statement.executeUpdate()
                    }
                }
            }
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun auditedDeleteKeepsTheEnrollmentLink() {
        val schema = schemaName()
        try {
            flyway(schema, null).migrate()
            val enrollmentId = UUID.randomUUID()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, enrollmentId, "PENDING")
            insertAudit(schema, invoiceId, enrollmentId)

            dataSource.connection.use { connection ->
                connection.prepareStatement("DELETE FROM $schema.invoices WHERE id = ?").use { statement ->
                    statement.setObject(1, invoiceId)
                    statement.executeUpdate()
                }
            }

            assertEquals(enrollmentId, enrollmentLink(schema, invoiceId))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun truncateWithoutAnAuditRowIsRejected() {
        val schema = schemaName()
        try {
            flyway(schema, null).migrate()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, UUID.randomUUID(), "PENDING")

            val failure =
                assertThrows<java.sql.SQLException> {
                    dataSource.connection.use { connection ->
                        connection.createStatement().execute("TRUNCATE $schema.invoices, $schema.payments")
                    }
                }

            assertEquals("P0001", failure.sqlState)
            assertTrue(failure.message!!.contains("enrollment link was not audited"))
            assertEquals(1, countInvoice(schema, invoiceId))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun truncateAfterAnAuditRowKeepsTheEnrollmentLink() {
        val schema = schemaName()
        try {
            flyway(schema, null).migrate()
            val enrollmentId = UUID.randomUUID()
            val invoiceId = UUID.randomUUID()
            insertInvoice(schema, invoiceId, enrollmentId, "PENDING")
            insertAudit(schema, invoiceId, enrollmentId)

            dataSource.connection.use { connection ->
                connection.createStatement().execute("TRUNCATE $schema.invoices, $schema.payments")
            }

            assertEquals(0, countInvoice(schema, invoiceId))
            assertEquals(enrollmentId, enrollmentLink(schema, invoiceId))
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun reconciliationDetachesAnInvoiceWhoseAuditRowAlreadyExists() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.1").migrate()
            val enrollmentId = UUID.randomUUID()
            val keeper = UUID.fromString("00000000-0000-0000-0000-00000000c001")
            val retired = UUID.fromString("00000000-0000-0000-0000-00000000c002")
            insertInvoice(schema, keeper, enrollmentId, "PENDING")
            insertInvoice(schema, retired, enrollmentId, "CANCELLED")
            insertPayment(schema, UUID.randomUUID(), keeper)
            insertAudit(schema, retired, enrollmentId)

            reconcile(schema)

            assertEquals(null, invoiceEnrollment(schema, retired))
            assertEquals(enrollmentId, invoiceEnrollment(schema, keeper))
            assertEquals(enrollmentId, enrollmentLink(schema, retired))
            flyway(schema, null).migrate()
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun replayingACancelledEnrollmentDoesNotCreateAnotherInvoice() {
        val cancelledEnrollment = UUID.randomUUID()
        val cancelledInvoice = UUID.randomUUID()
        try {
            QuarkusTransaction.requiringNew().run {
                PanacheInvoiceRepository().insertIfAbsent(
                    Invoice(
                        InvoiceId(cancelledInvoice),
                        UUID.randomUUID(),
                        cancelledEnrollment,
                        BigDecimal("80.00"),
                        LocalDate.of(2026, 12, 1),
                        InvoiceStatus.CANCELLED,
                    ),
                )
            }
            generate.execute(payload(cancelledEnrollment, BigDecimal("80.00")))
            assertEquals(1, countEnrollment(cancelledEnrollment))
            assertEquals("CANCELLED", status(cancelledInvoice))
        } finally {
            deleteEnrollment(cancelledEnrollment)
        }
    }

    @Test
    fun migrationFromThePriorReleasePreservesNonpositiveAndNonFiniteAmounts() {
        val schema = schemaName()
        try {
            flyway(schema, "1.0.7").migrate()
            val zeroInvoice = UUID.randomUUID()
            val nanInvoice = UUID.randomUUID()
            val zeroPayment = UUID.randomUUID()
            val studentId = UUID.randomUUID()
            dataSource.connection.use { connection ->
                connection
                    .prepareStatement(
                        "INSERT INTO $schema.invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 0.00, DATE '2026-12-20', 'PENDING')",
                    ).use { statement ->
                        statement.setObject(1, zeroInvoice)
                        statement.setObject(2, studentId)
                        statement.executeUpdate()
                    }
                connection
                    .prepareStatement(
                        "INSERT INTO $schema.invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 'NaN'::numeric, DATE '2026-12-20', 'PENDING')",
                    ).use { statement ->
                        statement.setObject(1, nanInvoice)
                        statement.setObject(2, studentId)
                        statement.executeUpdate()
                    }
                connection
                    .prepareStatement(
                        "INSERT INTO $schema.payments (id, invoice_id, amount, paid_at, method) VALUES (?, ?, 0.00, now(), 'CASH')",
                    ).use { statement ->
                        statement.setObject(1, zeroPayment)
                        statement.setObject(2, zeroInvoice)
                        statement.executeUpdate()
                    }
            }

            flyway(schema, null).migrate()

            assertEquals("0.00", amountText(schema, "invoices", zeroInvoice))
            assertEquals("NaN", amountText(schema, "invoices", nanInvoice))
            assertEquals("0.00", amountText(schema, "payments", zeroPayment))
            dataSource.connection.use { connection ->
                connection.prepareStatement("UPDATE $schema.invoices SET status = 'CANCELLED' WHERE id = ?").use { statement ->
                    statement.setObject(1, zeroInvoice)
                    statement.executeUpdate()
                }
            }
            assertEquals("CANCELLED", status(zeroInvoice, schema))
            val nanInsert =
                assertThrows<java.sql.SQLException> {
                    dataSource.connection.use { connection ->
                        connection
                            .prepareStatement(
                                "INSERT INTO $schema.invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 'NaN'::numeric, DATE '2026-12-20', 'PENDING')",
                            ).use { statement ->
                                statement.setObject(1, UUID.randomUUID())
                                statement.setObject(2, studentId)
                                statement.executeUpdate()
                            }
                    }
                }
            assertTrue(nanInsert.message!!.contains("billing amount must be positive"), nanInsert.message)
            assertThrows<java.sql.SQLException> {
                dataSource.connection.use { connection ->
                    connection
                        .prepareStatement(
                            "INSERT INTO $schema.invoices (id, student_id, amount, due_date, status) VALUES (?, ?, 'Infinity'::numeric, DATE '2026-12-20', 'PENDING')",
                        ).use { statement ->
                            statement.setObject(1, UUID.randomUUID())
                            statement.setObject(2, studentId)
                            statement.executeUpdate()
                        }
                }
            }
            assertEquals("NaN", amountText(schema, "invoices", nanInvoice))
        } finally {
            dropSchema(schema)
        }
    }

    private fun amountText(
        schema: String,
        table: String,
        id: UUID,
    ): String =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT amount::text FROM $schema.$table WHERE id = ?").use { statement ->
                statement.setObject(1, id)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getString(1)
                }
            }
        }

    private fun status(
        invoiceId: UUID,
        schema: String,
    ): String =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT status FROM $schema.invoices WHERE id = ?").use { statement ->
                statement.setObject(1, invoiceId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getString(1)
                }
            }
        }

    private fun payload(
        enrollmentId: UUID,
        price: BigDecimal,
    ) = EnrollmentCreatedPayload(
        enrollmentId = enrollmentId,
        studentId = UUID.randomUUID(),
        batchId = UUID.randomUUID(),
        courseId = UUID.randomUUID(),
        coursePrice = price,
    )

    private fun flyway(
        schema: String,
        target: String?,
    ): Flyway {
        val configured =
            Flyway
                .configure()
                .dataSource(dataSource)
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(true)
                .locations("classpath:db/migration")
        if (target != null) configured.target(target)
        return configured.load()
    }

    private fun insertInvoice(
        schema: String,
        id: UUID,
        enrollmentId: UUID?,
        status: String,
    ) {
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO $schema.invoices (id, student_id, enrollment_id, amount, due_date, status) VALUES (?, ?, ?, ?, ?, ?)",
                ).use { statement ->
                    statement.setObject(1, id)
                    statement.setObject(2, UUID.randomUUID())
                    statement.setObject(3, enrollmentId)
                    statement.setBigDecimal(4, BigDecimal("100.00"))
                    statement.setDate(5, Date.valueOf(LocalDate.of(2026, 12, 20)))
                    statement.setString(6, status)
                    statement.executeUpdate()
                }
        }
    }

    private fun insertPayment(
        schema: String,
        paymentId: UUID,
        invoiceId: UUID,
    ) {
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO $schema.payments (id, invoice_id, amount, paid_at, method) VALUES (?, ?, ?, now(), 'CARD')",
                ).use { statement ->
                    statement.setObject(1, paymentId)
                    statement.setObject(2, invoiceId)
                    statement.setBigDecimal(3, BigDecimal("10.00"))
                    statement.executeUpdate()
                }
        }
    }

    private fun countInvoices(
        schema: String,
        enrollmentId: UUID,
    ): Long = queryCount("SELECT COUNT(*) FROM $schema.invoices WHERE enrollment_id = ?", enrollmentId)

    private fun countPayments(
        schema: String,
        paymentId: UUID,
    ): Long = queryCount("SELECT COUNT(*) FROM $schema.payments WHERE id = ?", paymentId)

    private fun countNullEnrollmentInvoices(schema: String): Long =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT COUNT(*) FROM $schema.invoices WHERE enrollment_id IS NULL").use { statement ->
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
        }

    private fun queryCount(
        sql: String,
        id: UUID,
    ): Long =
        dataSource.connection.use { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.setObject(1, id)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
        }

    private fun countEnrollment(enrollmentId: UUID): Long =
        QuarkusTransaction.requiringNew().call {
            (
                entityManager
                    .createNativeQuery("SELECT COUNT(*) FROM invoices WHERE enrollment_id = ?1")
                    .setParameter(1, enrollmentId)
                    .singleResult as Number
            ).toLong()
        }

    private fun status(invoiceId: UUID): String =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT status FROM invoices WHERE id = ?1")
                .setParameter(1, invoiceId)
                .singleResult
                .toString()
        }

    private fun deleteEnrollment(enrollmentId: UUID) {
        QuarkusTransaction.requiringNew().run {
            entityManager
                .createNativeQuery(
                    """
                    INSERT INTO enrollment_invoice_link (invoice_id, enrollment_id, recorded_at)
                    SELECT id, enrollment_id, now()
                    FROM invoices
                    WHERE enrollment_id = ?1
                    ON CONFLICT (invoice_id) DO NOTHING
                    """.trimIndent(),
                ).setParameter(1, enrollmentId)
                .executeUpdate()
            entityManager
                .createNativeQuery(
                    """
                    DELETE FROM outbox_events
                    WHERE payload->>'invoiceId' IN (SELECT id::text FROM invoices WHERE enrollment_id = ?1)
                    """.trimIndent(),
                ).setParameter(1, enrollmentId)
                .executeUpdate()
            entityManager
                .createNativeQuery(
                    "DELETE FROM payments WHERE invoice_id IN (SELECT id FROM invoices WHERE enrollment_id = ?1)",
                ).setParameter(1, enrollmentId)
                .executeUpdate()
            entityManager
                .createNativeQuery("DELETE FROM invoices WHERE enrollment_id = ?1")
                .setParameter(1, enrollmentId)
                .executeUpdate()
        }
    }

    private fun reconcile(schema: String) {
        val sql =
            checkNotNull(javaClass.classLoader.getResource("db/preflight/reconcile-duplicate-enrollment-invoices.sql"))
                .readText()
        dataSource.connection.use { connection ->
            val previous = connection.autoCommit
            connection.autoCommit = false
            try {
                connection.createStatement().execute("SET search_path TO $schema")
                sql
                    .split(";")
                    .map { statement ->
                        statement
                            .lines()
                            .filter { !it.trim().startsWith("--") }
                            .joinToString("\n")
                            .trim()
                    }.filter { it.isNotEmpty() && !it.equals("BEGIN", true) && !it.equals("COMMIT", true) }
                    .forEach { statement -> connection.createStatement().execute(statement) }
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            } finally {
                connection.createStatement().execute("SET search_path TO public")
                connection.autoCommit = previous
            }
        }
    }

    private fun enrollmentLink(
        schema: String,
        invoiceId: UUID,
    ): UUID? =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT enrollment_id FROM $schema.enrollment_invoice_link WHERE invoice_id = ?").use { statement ->
                statement.setObject(1, invoiceId)
                statement.executeQuery().use { result ->
                    if (!result.next()) return null
                    result.getObject(1) as UUID
                }
            }
        }

    private fun countInvoice(
        schema: String,
        invoiceId: UUID,
    ): Long =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT COUNT(*) FROM $schema.invoices WHERE id = ?").use { statement ->
                statement.setObject(1, invoiceId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
        }

    private fun invoiceStatus(
        schema: String,
        invoiceId: UUID,
    ): String =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT status FROM $schema.invoices WHERE id = ?").use { statement ->
                statement.setObject(1, invoiceId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getString(1)
                }
            }
        }

    private fun countRemindable(
        schema: String,
        invoiceId: UUID,
    ): Long =
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "SELECT COUNT(*) FROM $schema.invoices WHERE id = ? AND status = 'PENDING' AND reminder_sent_at IS NULL",
                ).use { statement ->
                    statement.setObject(1, invoiceId)
                    statement.executeQuery().use { result ->
                        result.next()
                        result.getLong(1)
                    }
                }
        }

    private fun countOverdue(
        schema: String,
        invoiceId: UUID,
    ): Long =
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "SELECT COUNT(*) FROM $schema.invoices WHERE id = ? AND status = 'PENDING' AND due_date < DATE '2026-12-31'",
                ).use { statement ->
                    statement.setObject(1, invoiceId)
                    statement.executeQuery().use { result ->
                        result.next()
                        result.getLong(1)
                    }
                }
        }

    private fun invoiceEnrollment(
        schema: String,
        invoiceId: UUID,
    ): UUID? =
        dataSource.connection.use { connection ->
            connection.prepareStatement("SELECT enrollment_id FROM $schema.invoices WHERE id = ?").use { statement ->
                statement.setObject(1, invoiceId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getObject(1) as UUID?
                }
            }
        }

    private fun invoiceId(enrollmentId: UUID): UUID =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT id FROM invoices WHERE enrollment_id = ?1")
                .setParameter(1, enrollmentId)
                .singleResult as UUID
        }

    private fun insertAudit(
        schema: String,
        invoiceId: UUID,
        enrollmentId: UUID,
    ) {
        dataSource.connection.use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO $schema.enrollment_invoice_link (invoice_id, enrollment_id, recorded_at) VALUES (?, ?, now())",
                ).use { statement ->
                    statement.setObject(1, invoiceId)
                    statement.setObject(2, enrollmentId)
                    statement.executeUpdate()
                }
        }
    }

    private fun dropSchema(schema: String) {
        dataSource.connection.use { connection ->
            connection.createStatement().execute("DROP SCHEMA IF EXISTS $schema CASCADE")
        }
    }

    private fun schemaName() = "dpp14_" + UUID.randomUUID().toString().replace("-", "")
}
