package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import io.smallrye.common.annotation.Identifier
import io.smallrye.reactive.messaging.IncomingInterceptor
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.reactive.messaging.Message
import java.util.concurrent.CopyOnWriteArrayList

/** Records how class-events deliveries were settled. An ignored event stores nothing, so this is its only trace. */
@ApplicationScoped
@Identifier("class-events")
class SettlementProbe : IncomingInterceptor {
    val acknowledged: MutableList<String> = CopyOnWriteArrayList()
    val rejected: MutableList<String> = CopyOnWriteArrayList()

    override fun onMessageAck(message: Message<*>) {
        acknowledged.add(routingKey(message))
    }

    override fun onMessageNack(
        message: Message<*>,
        failure: Throwable,
    ) {
        rejected.add(routingKey(message))
    }

    private fun routingKey(message: Message<*>) = message.getMetadata(IncomingRabbitMQMetadata::class.java).orElseThrow().routingKey
}
