package org.rnair.driveplusplus.userservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata
import jakarta.inject.Singleton
import org.eclipse.microprofile.reactive.messaging.Channel
import org.eclipse.microprofile.reactive.messaging.Emitter
import org.eclipse.microprofile.reactive.messaging.Message
import org.rnair.driveplusplus.userservice.infrastructure.outbox.OutboxSender
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage

/** The channel sets publish-confirms=true, so the message is acked only after the broker confirms it. */
@Singleton
class RabbitMqOutboxSender(
    @Channel("dpp-events-out") private val emitter: Emitter<EventEnvelope<*>>,
) : OutboxSender {
    override fun send(envelope: EventEnvelope<*>): CompletableFuture<Void> {
        val confirmation = CompletableFuture<Void>()
        val message =
            Message
                .of(
                    envelope,
                    {
                        confirmation.complete(null)
                        CompletableFuture.completedFuture<Void>(null) as CompletionStage<Void>
                    },
                    { cause ->
                        confirmation.completeExceptionally(cause)
                        CompletableFuture.completedFuture<Void>(null) as CompletionStage<Void>
                    },
                ).addMetadata(OutgoingRabbitMQMetadata.builder().withRoutingKey(envelope.eventType).build())
        emitter.send(message)
        return confirmation
    }
}
