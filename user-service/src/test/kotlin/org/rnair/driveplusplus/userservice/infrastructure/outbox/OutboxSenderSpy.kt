package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.outbox.OutboxSender
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/** Confirms every send immediately and remembers what it was given. */
class OutboxSenderSpy : OutboxSender {
    val sent = CopyOnWriteArrayList<EventEnvelope<*>>()

    override fun send(envelope: EventEnvelope<*>): CompletableFuture<Void> {
        sent += envelope
        return CompletableFuture.completedFuture(null)
    }
}
