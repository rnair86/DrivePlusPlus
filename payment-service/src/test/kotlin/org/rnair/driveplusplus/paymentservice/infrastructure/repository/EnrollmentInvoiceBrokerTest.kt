package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import com.rabbitmq.client.ConnectionFactory
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.junit.QuarkusTestProfile
import io.quarkus.test.junit.TestProfile
import io.vertx.core.json.JsonObject
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollment
import java.math.BigDecimal
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@QuarkusTest
@TestProfile(EnrollmentInvoiceBrokerProfile::class)
class EnrollmentInvoiceBrokerTest {
    @Inject
    lateinit var generate: GenerateInvoiceOnEnrollment

    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun concurrentEnrollmentEventsProduceOneConfirmedInvoiceEvent() {
        val enrollmentId = UUID.randomUUID()
        val body =
            EnrollmentCreatedPayload(
                enrollmentId = enrollmentId,
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("150.00"),
            )
        val probe = InvoiceCreatedProbe.open()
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
            val committed = committedInvoiceId(enrollmentId)
            assertEquals(listOf(committed), invoiceCreatedInvoiceIds())
            assertEquals(listOf(committed), probe.collect(windowMs = 5_000))
        } finally {
            probe.close()
        }
    }

    private fun committedInvoiceId(enrollmentId: UUID): String =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery("SELECT id::text FROM invoices WHERE enrollment_id = ?1")
                .setParameter(1, enrollmentId)
                .singleResult as String
        }

    private fun invoiceCreatedInvoiceIds(): List<String> =
        QuarkusTransaction.requiringNew().call {
            @Suppress("UNCHECKED_CAST")
            entityManager
                .createNativeQuery(
                    """
                    SELECT payload->>'invoiceId'
                    FROM outbox_events
                    WHERE event_type = 'payment.invoice.created'
                    ORDER BY id
                    """.trimIndent(),
                ).resultList as List<String>
        }
}

class EnrollmentInvoiceBrokerProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        mapOf(
            "dpp.outbox.relay.enabled" to "true",
            "dpp.outbox.cleanup.enabled" to "false",
            "dpp.outbox.relay.interval" to "200ms",
            "dpp.outbox.relay.backoff-base" to "0s",
            "dpp.outbox.relay.backoff-max" to "0s",
        )

    override fun testResources() =
        listOf(
            QuarkusTestProfile.TestResourceEntry(PaymentDisposableSchemaResource::class.java),
            QuarkusTestProfile.TestResourceEntry(PaymentDisposableExchangeResource::class.java),
        )
}

class PaymentDisposableSchemaResource : QuarkusTestResourceLifecycleManager {
    private val schema = "pay_race_" + UUID.randomUUID().toString().replace("-", "")
    private val host = System.getenv("POSTGRES_HOST") ?: "localhost"

    override fun start(): Map<String, String> {
        connection().use { it.createStatement().execute("create schema $schema") }
        return mapOf(
            "quarkus.datasource.jdbc.url" to
                "jdbc:postgresql://$host:${System.getenv("POSTGRES_PORT") ?: "11432"}/payment?currentSchema=$schema",
            "quarkus.flyway.schemas" to schema,
            "quarkus.flyway.default-schema" to schema,
        )
    }

    override fun stop() {
        connection().use { it.createStatement().execute("drop schema if exists $schema cascade") }
    }

    private fun connection() =
        DriverManager.getConnection("jdbc:postgresql://$host:${System.getenv("POSTGRES_PORT") ?: "11432"}/payment", "payment", "payment123")
}

class PaymentDisposableExchangeResource : QuarkusTestResourceLifecycleManager {
    private val exchange = "dpp.events.test." + UUID.randomUUID()
    private val host = System.getenv("RABBITMQ_HOST") ?: "localhost"

    override fun start(): Map<String, String> {
        connection().use { connection ->
            connection.createChannel().use { it.exchangeDeclare(exchange, "topic", false, false, null) }
        }
        return mapOf(
            "dpp.outbox.rabbitmq.host" to host,
            "dpp.outbox.rabbitmq.port" to (System.getenv("RABBITMQ_PORT") ?: "11672"),
            "dpp.outbox.rabbitmq.exchange" to exchange,
            "dpp.outbox.rabbitmq.username" to "admin_user",
            "dpp.outbox.rabbitmq.password" to "AdminPassword123",
        )
    }

    override fun stop() {
        connection().use { connection ->
            connection.createChannel().use { it.exchangeDelete(exchange) }
        }
    }

    private fun connection() =
        ConnectionFactory()
            .apply {
                this.host = host
                this.port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                username = "admin_user"
                password = "AdminPassword123"
            }.newConnection()
}

private class InvoiceCreatedProbe(
    private val connection: com.rabbitmq.client.Connection,
    private val channel: com.rabbitmq.client.Channel,
    private val queue: String,
) : AutoCloseable {
    fun collect(windowMs: Long): List<String> {
        val invoiceIds = mutableListOf<String>()
        val deadline = System.currentTimeMillis() + windowMs
        while (System.currentTimeMillis() < deadline) {
            val message = channel.basicGet(queue, true)
            if (message == null) {
                Thread.sleep(50)
                continue
            }
            val payload = JsonObject(String(message.body)).getJsonObject("payload")
            invoiceIds += payload.getString("invoiceId")
        }
        return invoiceIds
    }

    override fun close() {
        runCatching { connection.close() }
    }

    companion object {
        fun open(): InvoiceCreatedProbe {
            val config = ConfigProvider.getConfig()
            val host = config.getValue("dpp.outbox.rabbitmq.host", String::class.java)
            val port = config.getValue("dpp.outbox.rabbitmq.port", Int::class.java)
            val exchange = config.getValue("dpp.outbox.rabbitmq.exchange", String::class.java)
            val connection =
                ConnectionFactory()
                    .apply {
                        this.host = host
                        this.port = port
                        username = "admin_user"
                        password = "AdminPassword123"
                    }.newConnection()
            val channel = connection.createChannel()
            val queue = channel.queueDeclare("", false, true, true, null).queue
            channel.queueBind(queue, exchange, "payment.invoice.created")
            return InvoiceCreatedProbe(connection, channel, queue)
        }
    }
}
