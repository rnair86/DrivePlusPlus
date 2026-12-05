package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import java.util.concurrent.CompletableFuture

interface OutboxSender {
    /** The future completes normally only after the broker confirmed the message. */
    fun send(envelope: EventEnvelope<*>): CompletableFuture<Void>
}
