package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.OutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.arc.Arc
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.config.ConfigProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.FindDueReminderInvoicesUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollmentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.MarkOverdueInvoicesUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPaymentUseCase
import org.rnair.driveplusplus.paymentservice.infrastructure.repository.PanacheInvoiceRepository
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class PaymentOutboxIntegrationTest {
    @Inject lateinit var entityManager: EntityManager

    @Inject lateinit var invoices: PanacheInvoiceRepository

    @Inject lateinit var create: CreateInvoiceUseCase

    @Inject lateinit var payments: RecordPaymentUseCase

    @Inject lateinit var reminders: FindDueReminderInvoicesUseCase

    @Inject lateinit var overdue: MarkOverdueInvoicesUseCase

    @Inject lateinit var enrollment: GenerateInvoiceOnEnrollmentUseCase

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun aCommittedChangeHasItsEventAndARolledBackChangeHasNone() {
        val created = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.of(2026, 12, 20)).id.value }
        assertEquals(listOf("payment.invoice.created"), types(created))
        assertNull(publishedAt(created))

        val paid =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.of(2026, 12, 20))
                payments.execute(invoice.id, BigDecimal("10.10"), "CASH")
                invoice.id.value
            }
        assertEquals(listOf("payment.received"), types(paid).filter { it == "payment.received" })

        val reminded =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(1))
                reminders.execute()
                invoice.id.value
            }
        assertEquals(listOf("payment.reminder.due"), types(reminded).filter { it == "payment.reminder.due" })

        val late =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().minusDays(1))
                overdue.execute()
                invoice.id.value
            }
        assertEquals("OVERDUE", status(late))
        assertEquals(listOf("payment.overdue"), types(late).filter { it == "payment.overdue" })

        val student = UUID.randomUUID()
        assertThrowsRollback {
            create.execute(student, null, BigDecimal("10.10"), LocalDate.of(2026, 12, 20))
        }
        assertEquals(0, count("SELECT count(*) FROM invoices WHERE student_id = ?1", student))
        assertEquals(
            0,
            query("SELECT count(*) FROM outbox_events WHERE payload->>'studentId' = ?1", student.toString()).single().toLong(),
        )
    }

    @Test
    fun aFailedSendKeepsTheEventAndTheRecoveryPublishesTheSameId() {
        relay(sender).drain()
        purgePaymentQueue()
        val invoiceId =
            committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.of(2026, 12, 20)).id.value }
        val eventId = eventId(invoiceId, "payment.invoice.created")
        val failing =
            object : OutboxSender {
                override fun send(envelope: com.rnair.drivingplusplus.commons.event.EventEnvelope<*>): CompletableFuture<Void> =
                    CompletableFuture<Void>().also { it.completeExceptionally(IllegalStateException("broker down")) }
            }
        val broken = relay(failing)
        assertEquals(0, broken.drain())
        assertNull(publishedAt(invoiceId))
        assertEquals(eventId, eventId(invoiceId, "payment.invoice.created"))

        assertEquals(1, relay(sender).drain())
        val delivery = takePaymentMessage()
        assertEquals(2, delivery.deliveryMode)
        assertEquals("payment.invoice.created", delivery.routingKey)
        assertTrue(delivery.body.contains(eventId.toString()), delivery.body)
        assertTrue(delivery.body.contains("10.10"), delivery.body)
        assertEquals(eventId, eventId(invoiceId, "payment.invoice.created"))
    }

    @Test
    fun overlappingReminderAndOverdueRunsEmitOneEventForTheClaimedRow() {
        val due = committed { create.execute(UUID.randomUUID(), null, BigDecimal("20.00"), LocalDate.now().plusDays(1)).id.value }
        overlappingClaims(due, reminders = true)
        reminders.execute()
        assertEquals(1, types(due).count { it == "payment.reminder.due" })

        val late = committed { create.execute(UUID.randomUUID(), null, BigDecimal("20.00"), LocalDate.now().minusDays(2)).id.value }
        overlappingClaims(late, reminders = false)
        overdue.execute()
        assertEquals("OVERDUE", status(late))
        assertEquals(1, types(late).count { it == "payment.overdue" })
    }

    @Test
    fun replayingAnEnrollmentCreatesOneInvoiceAndOneEvent() {
        val enrollmentId = UUID.randomUUID()
        val payload =
            EnrollmentCreatedPayload(enrollmentId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), BigDecimal("80.00"))
        enrollment.execute(payload)
        enrollment.execute(payload)
        assertEquals(1, count("SELECT count(*) FROM invoices WHERE enrollment_id = ?1", enrollmentId))
        assertEquals(
            1,
            count(
                "SELECT count(*) FROM outbox_events WHERE event_type = 'payment.invoice.created' AND payload->>'invoiceId' IN (SELECT id::text FROM invoices WHERE enrollment_id = ?1)",
                enrollmentId,
            ),
        )
    }

    @Test
    fun theOutboxPublisherIsTheOnlyPaymentPublisher() {
        val publishers = Arc.container().select(DomainEventPublisher::class.java)
        assertTrue(publishers.isResolvable && !publishers.isAmbiguous)
        assertTrue(publisher is OutboxEventPublisher)
    }

    private fun overlappingClaims(
        invoiceId: UUID,
        reminders: Boolean,
    ) {
        val release = CountDownLatch(1)
        val claimed = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val held =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        val rows = if (reminders) invoices.claimDueReminders(3) else invoices.claimOverdue(LocalDate.now())
                        assertEquals(listOf(invoiceId), rows.map { it.id.value })
                        claimed.countDown()
                        release.await(20, TimeUnit.SECONDS)
                        throw IllegalStateException("release the claim")
                    }
                }
            assertTrue(claimed.await(20, TimeUnit.SECONDS))
            val skipped =
                QuarkusTransaction.requiringNew().call {
                    if (reminders) invoices.claimDueReminders(3) else invoices.claimOverdue(LocalDate.now())
                }
            assertEquals(emptyList<UUID>(), skipped.map { it.id.value })
            release.countDown()
            runCatching { held.get(20, TimeUnit.SECONDS) }
            assertEquals("PENDING", status(invoiceId))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private fun relay(sender: OutboxSender) =
        OutboxRelay(repository, sender, SendEveryEvent(), mapper, Duration.ofSeconds(5), 20, Duration.ZERO, Duration.ZERO)

    private fun committed(work: () -> UUID): UUID = QuarkusTransaction.requiringNew().call(work)

    private fun assertThrowsRollback(work: () -> Unit) {
        val failed =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    work()
                    throw IllegalStateException("roll back")
                }
            }
        assertTrue(failed.exceptionOrNull() is IllegalStateException)
    }

    private fun types(invoiceId: UUID): List<String> =
        query("SELECT event_type FROM outbox_events WHERE payload->>'invoiceId' = ?1 ORDER BY id", invoiceId.toString())

    private fun eventId(
        invoiceId: UUID,
        type: String,
    ): UUID =
        UUID.fromString(
            query(
                "SELECT event_id::text FROM outbox_events WHERE payload->>'invoiceId' = ?1 AND event_type = ?2",
                invoiceId.toString(),
                type,
            ).single(),
        )

    private fun publishedAt(invoiceId: UUID): String? =
        query(
            "SELECT coalesce(published_at::text, '') FROM outbox_events WHERE payload->>'invoiceId' = ?1 AND event_type = 'payment.invoice.created'",
            invoiceId.toString(),
        ).single().ifEmpty { null }

    private fun status(invoiceId: UUID): String = query("SELECT status FROM invoices WHERE id = ?1", invoiceId).single()

    private fun count(
        sql: String,
        id: UUID,
    ): Long = query(sql, id).single().toLong()

    private fun query(
        sql: String,
        vararg parameters: Any,
    ): List<String> =
        QuarkusTransaction.requiringNew().call {
            val query = entityManager.createNativeQuery(sql)
            parameters.forEachIndexed { index, value -> query.setParameter(index + 1, value) }
            query.resultList.map { it.toString() }
        }

    private fun purgePaymentQueue() {
        paymentChannel { it.queuePurge("${exchange()}.payment") }
    }

    private fun exchange() = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java)

    private fun paymentChannel(action: (com.rabbitmq.client.Channel) -> Unit) {
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }

    private fun takePaymentMessage(): Delivery {
        val exchange = ConfigProvider.getConfig().getValue("dpp.outbox.rabbitmq.exchange", String::class.java)
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection ->
            connection.createChannel().use { channel ->
                val message = channel.basicGet("$exchange.payment", true)
                checkNotNull(message) { "no payment event reached the disposable queue" }
                return Delivery(
                    message.envelope.routingKey,
                    message.props.deliveryMode,
                    String(message.body),
                )
            }
        }
    }

    private data class Delivery(
        val routingKey: String,
        val deliveryMode: Int,
        val body: String,
    )
}
