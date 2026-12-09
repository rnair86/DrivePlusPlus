package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import io.smallrye.common.annotation.Identifier
import io.smallrye.reactive.messaging.IncomingInterceptor
import io.smallrye.reactive.messaging.rabbitmq.IncomingRabbitMQMetadata
import io.vertx.core.buffer.Buffer
import io.vertx.core.json.JsonObject
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.reactive.messaging.Message
import java.util.concurrent.CopyOnWriteArrayList

/** Records how class-events deliveries were settled. An ignored event stores nothing, so this is its only trace. */
@ApplicationScoped
@Identifier("class-events")
class SettlementProbe : IncomingInterceptor {
    val acknowledged: MutableList<String> = CopyOnWriteArrayList()
    val rejected: MutableList<String> = CopyOnWriteArrayList()
    val acknowledgedEventIds: MutableList<String> = CopyOnWriteArrayList()

    override fun onMessageAck(message: Message<*>) {
        acknowledged.add(routingKey(message))
        eventId(message)?.let { acknowledgedEventIds.add(it) }
    }

    override fun onMessageNack(
        message: Message<*>,
        failure: Throwable,
    ) {
        rejected.add(routingKey(message))
    }

    private fun routingKey(message: Message<*>) = message.getMetadata(IncomingRabbitMQMetadata::class.java).orElseThrow().routingKey

    private fun eventId(message: Message<*>): String? {
        val json =
            when (val payload = message.payload) {
                is JsonObject -> payload
                is Buffer -> runCatching { JsonObject(payload.toString()) }.getOrNull()
                is String -> runCatching { JsonObject(payload) }.getOrNull()
                is ByteArray -> runCatching { JsonObject(String(payload)) }.getOrNull()
                else -> null
            } ?: return null
        return json.getString("eventId")?.takeIf { it.isNotEmpty() }
    }
}
