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
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.FindDueReminderInvoices
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollment
import org.rnair.driveplusplus.paymentservice.application.usecase.MarkOverdueInvoices
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPayment
import org.rnair.driveplusplus.paymentservice.infrastructure.repository.PanacheInvoiceRepository
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class PaymentOutboxIntegrationTest {
    @Inject lateinit var entityManager: EntityManager

    @Inject lateinit var invoices: PanacheInvoiceRepository

    @Inject lateinit var create: CreateInvoice

    @Inject lateinit var payments: RecordPayment

    @Inject lateinit var reminders: FindDueReminderInvoices

    @Inject lateinit var overdue: MarkOverdueInvoices

    @Inject lateinit var enrollment: GenerateInvoiceOnEnrollment

    @Inject lateinit var repository: OutboxRepository

    @Inject lateinit var sender: OutboxSender

    @Inject lateinit var mapper: ObjectMapper

    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun aCommittedChangeHasItsEventAndARolledBackChangeHasNone() {
        val created = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30)).id.value }
        assertEquals(listOf("payment.invoice.created"), types(created))
        assertNull(publishedAtEvent(eventId(created, "payment.invoice.created")))

        val paid =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30))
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
                reminders.execute()
                overdue.execute()
                invoice.id.value
            }
        assertEquals("OVERDUE", status(late))
        assertEquals(listOf("payment.reminder.due"), types(late).filter { it == "payment.reminder.due" })
        assertEquals(listOf("payment.overdue"), types(late).filter { it == "payment.overdue" })

        val student = UUID.randomUUID()
        forcedRollback { create.execute(student, null, BigDecimal("10.10"), LocalDate.now().plusDays(30)) }
        assertEquals(0, count("SELECT count(*) FROM invoices WHERE student_id = ?1", student))
        assertEquals(0, query("SELECT count(*) FROM outbox_events WHERE payload->>'studentId' = ?1", student.toString()).single().toLong())

        val unpaid = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30)).id.value }
        forcedRollback {
            payments.execute(
                org.rnair.driveplusplus.paymentservice.core.models
                    .InvoiceId(unpaid),
                BigDecimal("1.00"),
                "CASH",
            )
        }
        assertEquals("PENDING", status(unpaid))
        assertEquals(0, count("SELECT count(*) FROM payments WHERE invoice_id = ?1", unpaid))
        assertEquals(listOf("payment.invoice.created"), types(unpaid))

        val due = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(1)).id.value }
        forcedRollback { reminders.execute() }
        assertEquals("", reminderAt(due))
        assertEquals(listOf("payment.invoice.created"), types(due))

        val past = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().minusDays(1)).id.value }
        reminders.execute()
        assertTrue(reminderAt(past).isNotEmpty())
        forcedRollback { overdue.execute() }
        assertEquals("PENDING", status(past))
        assertEquals(emptyList<String>(), types(past).filter { it == "payment.overdue" })
    }

    @Test
    fun aBrokerOutageKeepsEveryEventAndANewRelayPublishesTheSameIds() {
        while (relay(sender).drain() > 0) {
        }
        purgePaymentQueue()
        val warmup = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30)).id.value }
        val warmupId = eventId(warmup, "payment.invoice.created")
        assertTrue(relay(sender).drain() >= 1)
        val warmupDelivered = takePaymentMessages().any { json(it.body).get("eventId").asText() == warmupId.toString() }
        assertTrue(warmupDelivered)
        purgePaymentQueue()
        val created = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30)).id.value }
        val paid =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().plusDays(30))
                payments.execute(invoice.id, BigDecimal("10.10"), "CASH")
                invoice.id.value
            }
        val reminded = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.50"), LocalDate.now().plusDays(1)).id.value }
        reminders.execute()
        val late = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().minusDays(1)).id.value }
        reminders.execute()
        overdue.execute()
        val expected =
            listOf(
                eventId(created, "payment.invoice.created"),
                eventId(paid, "payment.received"),
                eventId(reminded, "payment.reminder.due"),
                eventId(late, "payment.overdue"),
            )
        OutboxBrokerProxy.cut()
        var outageFailure: Throwable? = null
        try {
            assertEquals(0, relay(sender).drain())
        } catch (failure: Throwable) {
            outageFailure = failure
        } finally {
            try {
                OutboxBrokerProxy.start()
            } catch (restart: Throwable) {
                if (outageFailure == null) outageFailure = restart else outageFailure.addSuppressed(restart)
            }
        }
        if (outageFailure != null) throw outageFailure
        expected.forEach { id ->
            assertNull(publishedAtEvent(id))
            assertEquals(id, UUID.fromString(query("SELECT event_id::text FROM outbox_events WHERE event_id = ?1", id).single()))
        }
        assertTrue(attempts(expected.first()) >= 1)

        val restarted = relay(sender)
        var published = 0
        while (published < expected.size) {
            val batch = restarted.drain()
            if (batch == 0) break
            published += batch
        }
        assertTrue(published >= expected.size)
        val deliveries = takePaymentMessages().associateBy { UUID.fromString(json(it.body).get("eventId").asText()) }
        expected.forEach { id -> assertContract(id, deliveries.getValue(id)) }
    }

    @Test
    fun aLockedInvoiceIsRemindedBeforeItCanBecomeOverdue() {
        val late = committed { create.execute(UUID.randomUUID(), null, BigDecimal("10.10"), LocalDate.now().minusDays(1)).id.value }
        val release = CountDownLatch(1)
        val locked = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val held =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        invoices.findByIdForUpdate(
                            org.rnair.driveplusplus.paymentservice.core.models
                                .InvoiceId(late),
                        )
                        locked.countDown()
                        release.await(20, TimeUnit.SECONDS)
                    }
                }
            assertTrue(locked.await(20, TimeUnit.SECONDS))
            reminders.execute()
            assertEquals(emptyList<String>(), types(late).filter { it == "payment.reminder.due" })
            release.countDown()
            held.get(20, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
        overdue.execute()
        assertEquals("PENDING", status(late))
        assertEquals(emptyList<String>(), types(late).filter { it == "payment.overdue" })
        reminders.execute()
        overdue.execute()
        assertEquals("OVERDUE", status(late))
        assertEquals(1, types(late).count { it == "payment.reminder.due" })
        assertEquals(1, types(late).count { it == "payment.overdue" })
    }

    @Test
    fun overlappingUseCasesQueueOneReminderAndOneOverdueEvent() {
        val due = committed { create.execute(UUID.randomUUID(), null, BigDecimal("20.00"), LocalDate.now().plusDays(1)).id.value }
        holdFirstUseCase { reminders.execute() }
        assertEquals(1, types(due).count { it == "payment.reminder.due" })
        assertTrue(reminderAt(due).isNotEmpty())

        val late =
            committed {
                val invoice = create.execute(UUID.randomUUID(), null, BigDecimal("20.00"), LocalDate.now().minusDays(2))
                reminders.execute()
                invoice.id.value
            }
        holdFirstUseCase { overdue.execute() }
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

    private fun holdFirstUseCase(work: () -> Unit) {
        val release = CountDownLatch(1)
        val claimed = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val held =
                executor.submit {
                    QuarkusTransaction.requiringNew().run {
                        work()
                        claimed.countDown()
                        if (!release.await(20, TimeUnit.SECONDS)) throw IllegalStateException("holder was never released")
                    }
                }
            assertTrue(claimed.await(20, TimeUnit.SECONDS))
            val second = Executors.newSingleThreadExecutor()
            var secondFailed: Throwable? = null
            try {
                second.submit { work() }.get(5, TimeUnit.SECONDS)
            } catch (failure: Throwable) {
                secondFailed = failure
            } finally {
                release.countDown()
                second.shutdownNow()
            }
            held.get(20, TimeUnit.SECONDS)
            if (secondFailed != null) throw secondFailed
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    private fun forcedRollback(work: () -> Unit) {
        val failed =
            runCatching {
                QuarkusTransaction.requiringNew().run {
                    work()
                    throw IllegalStateException("roll back")
                }
            }
        assertEquals("roll back", failed.exceptionOrNull()?.message)
    }

    private fun relay(sender: OutboxSender) =
        OutboxRelay(repository, sender, SendEveryEvent(), mapper, Duration.ofSeconds(5), 20, Duration.ZERO, Duration.ZERO)

    private fun committed(work: () -> UUID): UUID = QuarkusTransaction.requiringNew().call(work)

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

    private fun publishedAtEvent(eventId: UUID): String? =
        query("SELECT coalesce(published_at::text, '') FROM outbox_events WHERE event_id = ?1", eventId).single().ifEmpty { null }

    private fun attempts(eventId: UUID): Int =
        query("SELECT attempts::text FROM outbox_events WHERE event_id = ?1", eventId).single().toInt()

    private fun reminderAt(invoiceId: UUID): String =
        query("SELECT coalesce(reminder_sent_at::text, '') FROM invoices WHERE id = ?1", invoiceId).single()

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
                port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }

    private fun takePaymentMessages(): List<Delivery> {
        val found = mutableListOf<Delivery>()
        paymentChannel { channel ->
            var message = channel.basicGet("${exchange()}.payment", true)
            while (message != null) {
                found += Delivery(message.envelope.routingKey, message.props.deliveryMode, String(message.body))
                message = channel.basicGet("${exchange()}.payment", true)
            }
        }
        return found
    }

    private fun assertContract(
        eventId: UUID,
        delivery: Delivery,
    ) {
        val root = json(delivery.body)
        assertEquals(2, delivery.deliveryMode)
        val stored = query("SELECT event_type || '|' || source || '|' || version FROM outbox_events WHERE event_id = ?1", eventId).single()
        val storedType = stored.substringBefore('|')
        val storedSource = stored.substringAfter('|').substringBefore('|')
        val storedVersion = stored.substringAfterLast('|')
        assertEquals(storedType, delivery.routingKey)
        assertEquals(storedType, root.get("eventType").asText())
        assertEquals(storedSource, root.get("source").asText())
        assertEquals(storedVersion, root.get("version").asText())
        assertEquals(eventId.toString(), root.get("eventId").asText())
        val storedPayload = query("SELECT payload::text FROM outbox_events WHERE event_id = ?1", eventId).single()
        assertEquals(json(storedPayload), root.get("payload"))
        val payload = root.get("payload")
        val amount = payload.get("amount")
        assertTrue(amount != null && amount.isNumber, delivery.body)
        assertEquals(2, amount.decimalValue().scale(), delivery.body)
        val dueDate = payload.get("dueDate")
        if (dueDate != null) assertTrue(dueDate.isTextual && dueDate.asText().matches(Regex("""\d{4}-\d{2}-\d{2}""")), dueDate.toString())
        val paidAt = payload.get("paidAt")
        if (paidAt != null) java.time.Instant.parse(paidAt.asText())
        val occurred =
            query(
                "SELECT to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM outbox_events WHERE event_id = ?1",
                eventId,
            ).single()
        assertEquals(java.time.Instant.parse(occurred), java.time.Instant.parse(root.get("occurredAt").asText()))
        assertTrue(delivery.body.contains(eventId.toString()))
    }

    private fun json(body: String): com.fasterxml.jackson.databind.JsonNode =
        mapper
            .reader()
            .with(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .without(com.fasterxml.jackson.databind.cfg.JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .readTree(body)

    private data class Delivery(
        val routingKey: String,
        val deliveryMode: Int,
        val body: String,
    )
}
