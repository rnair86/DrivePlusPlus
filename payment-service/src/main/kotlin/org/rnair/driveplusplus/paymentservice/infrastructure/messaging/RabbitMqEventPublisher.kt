package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.messaging.AbstractRabbitMqEventPublisher
import jakarta.inject.Singleton
import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.TransactionManager
import org.eclipse.microprofile.reactive.messaging.Channel
import org.eclipse.microprofile.reactive.messaging.Emitter

@Singleton
class RabbitMqEventPublisher(
    @Channel("dpp-events-out") emitter: Emitter<EventEnvelope<*>>,
    private val transactionManager: TransactionManager,
) : AbstractRabbitMqEventPublisher(emitter) {
    override fun publish(envelope: EventEnvelope<*>) {
        val transaction = transactionManager.transaction
        if (transaction == null) {
            send(envelope)
            return
        }
        transaction.registerSynchronization(
            object : Synchronization {
                override fun beforeCompletion() = Unit

                override fun afterCompletion(status: Int) {
                    if (status == Status.STATUS_COMMITTED) {
                        send(envelope)
                    }
                }
            },
        )
    }

    private fun send(envelope: EventEnvelope<*>) {
        super.publish(envelope)
    }
}
