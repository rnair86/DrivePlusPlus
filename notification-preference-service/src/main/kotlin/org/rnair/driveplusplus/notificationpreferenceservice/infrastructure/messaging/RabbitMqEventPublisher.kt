package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.messaging.AbstractRabbitMqEventPublisher
import jakarta.inject.Singleton
import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.TransactionSynchronizationRegistry
import org.eclipse.microprofile.reactive.messaging.Channel
import org.eclipse.microprofile.reactive.messaging.Emitter
import org.jboss.logging.Logger

/**
 * Holds events until the surrounding transaction commits. A rolled-back write must never be observed by a
 * consumer: revisions are deduplicated downstream, so an escaped revision would collide with the next
 * committed write. Delivery after commit is still not durable; the outbox (DPP-9) replaces this class.
 */
@Singleton
class RabbitMqEventPublisher(
    @Channel("dpp-events-out") emitter: Emitter<EventEnvelope<*>>,
    private val transactions: TransactionSynchronizationRegistry,
) : AbstractRabbitMqEventPublisher(emitter) {
    private val log = Logger.getLogger(RabbitMqEventPublisher::class.java)

    override fun publish(envelope: EventEnvelope<*>) {
        when (transactions.transactionStatus) {
            Status.STATUS_NO_TRANSACTION -> super.publish(envelope)

            Status.STATUS_ACTIVE -> buffer(envelope)

            // Marked for rollback, rolling back or already rolled back: the write will not commit, so the event must not leave.
            else -> log.warnf("Event %s dropped: the transaction can no longer commit", envelope.eventId)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun buffer(envelope: EventEnvelope<*>) {
        var pending = transactions.getResource(PENDING_KEY) as MutableList<EventEnvelope<*>>?
        if (pending == null) {
            pending = mutableListOf()
            transactions.putResource(PENDING_KEY, pending)
            transactions.registerInterposedSynchronization(sendOnCommit(pending))
        }
        pending += envelope
    }

    private fun sendOnCommit(pending: List<EventEnvelope<*>>) =
        object : Synchronization {
            override fun beforeCompletion() = Unit

            override fun afterCompletion(status: Int) {
                if (status != Status.STATUS_COMMITTED) return
                pending.forEach {
                    try {
                        super@RabbitMqEventPublisher.publish(it)
                    } catch (failure: RuntimeException) {
                        log.errorf("Event %s was not sent after commit: %s", it.eventId, failure.javaClass.simpleName)
                    }
                }
            }
        }

    private companion object {
        const val PENDING_KEY = "dpp.pending-preference-events"
    }
}
