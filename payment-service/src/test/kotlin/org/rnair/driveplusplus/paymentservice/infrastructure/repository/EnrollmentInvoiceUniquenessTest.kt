package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import com.rabbitmq.client.ConnectionFactory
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
    fun repeatedConcurrentAndCancelledEnrollmentEventsCreateOneInvoice() {
        val cancelledEnrollment = UUID.randomUUID()
        val cancelledInvoice = UUID.randomUUID()
        val enrollmentId = UUID.randomUUID()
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

            val body = payload(enrollmentId, BigDecimal("150.00"))
            val events = invoiceCreatedQueue()
            try {
                val start = CountDownLatch(1)
                val finished = CountDownLatch(8)
                val failures = AtomicInteger()
                repeat(8) {
                    Thread {
                        start.await()
                        try {
                            generate.execute(body)
                        } catch (_: Exception) {
                            failures.incrementAndGet()
                        } finally {
                            finished.countDown()
                        }
                    }.start()
                }
                start.countDown()
                assertTrue(finished.await(30, TimeUnit.SECONDS))
                assertEquals(0, failures.get())
                assertEquals(1, countEnrollment(enrollmentId))
                val invoiceId = invoiceId(enrollmentId)
                assertEquals(1, events.countContaining(invoiceId.toString()))
            } finally {
                events.close()
            }
        } finally {
            deleteEnrollment(cancelledEnrollment)
            deleteEnrollment(enrollmentId)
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
            try {
                connection.createStatement().execute("SET search_path TO $schema")
                sql
                    .split(";")
                    .map { it.trim() }
                    .filter { statement -> statement.lines().any { it.isNotBlank() && !it.trim().startsWith("--") } }
                    .forEach { statement -> connection.createStatement().execute(statement) }
            } finally {
                connection.createStatement().execute("SET search_path TO public")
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

    private fun invoiceCreatedQueue(): InvoiceCreatedQueue {
        val factory =
            ConnectionFactory().apply {
                host = "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }
        val connection = factory.newConnection()
        val channel = connection.createChannel()
        val queue = channel.queueDeclare("", false, true, true, null).queue
        channel.queueBind(queue, "dpp.events", "payment.invoice.created")
        return InvoiceCreatedQueue(connection, channel, queue)
    }

    private fun dropSchema(schema: String) {
        dataSource.connection.use { connection ->
            connection.createStatement().execute("DROP SCHEMA IF EXISTS $schema CASCADE")
        }
    }

    private fun schemaName() = "dpp14_" + UUID.randomUUID().toString().replace("-", "")
}

private class InvoiceCreatedQueue(
    private val connection: com.rabbitmq.client.Connection,
    private val channel: com.rabbitmq.client.Channel,
    private val queue: String,
) : AutoCloseable {
    fun countContaining(text: String): Int {
        var seen = 0
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            val message = channel.basicGet(queue, true)
            if (message == null) {
                if (seen > 0) break
                Thread.sleep(100)
                continue
            }
            if (String(message.body).contains(text)) seen++
        }
        return seen
    }

    override fun close() {
        channel.close()
        connection.close()
    }
}
