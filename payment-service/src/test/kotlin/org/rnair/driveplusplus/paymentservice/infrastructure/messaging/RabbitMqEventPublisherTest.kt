package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.Transaction
import jakarta.transaction.TransactionManager
import org.eclipse.microprofile.reactive.messaging.Emitter
import org.eclipse.microprofile.reactive.messaging.Message
import org.junit.jupiter.api.Test

class RabbitMqEventPublisherTest {
    @Test
    fun publishesInvoiceEventOnlyAfterCommit() {
        val emitter = mockk<Emitter<EventEnvelope<*>>>()
        val transactionManager = mockk<TransactionManager>()
        val transaction = mockk<Transaction>()
        val synchronizations = mutableListOf<Synchronization>()
        every { transactionManager.transaction } returns transaction
        every { transaction.registerSynchronization(any()) } answers { synchronizations += firstArg<Synchronization>() }
        every { emitter.send(any<Message<EventEnvelope<*>>>()) } just runs
        val publisher = RabbitMqEventPublisher(emitter, transactionManager)
        val envelope = EventEnvelope(eventType = "payment.invoice.created", source = "payment-service", payload = "invoice")

        publisher.publish(envelope)
        verify(exactly = 0) { emitter.send(any<Message<EventEnvelope<*>>>()) }
        synchronizations.single().afterCompletion(Status.STATUS_ROLLEDBACK)
        verify(exactly = 0) { emitter.send(any<Message<EventEnvelope<*>>>()) }

        publisher.publish(envelope)
        synchronizations.last().afterCompletion(Status.STATUS_COMMITTED)
        verify(exactly = 1) { emitter.send(any<Message<EventEnvelope<*>>>()) }
    }
}
