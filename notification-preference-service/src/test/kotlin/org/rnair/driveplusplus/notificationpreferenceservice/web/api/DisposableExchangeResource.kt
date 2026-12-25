package org.rnair.driveplusplus.notificationpreferenceservice.web.api

import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import java.util.UUID

/**
 * Declares a throwaway topic exchange and points the outbox sender at it, so test events never
 * reach dpp.events and its durable consumer queues. The service user may only write to dpp.events, so the
 * test channel authenticates as the broker admin.
 */
class DisposableExchangeResource : QuarkusTestResourceLifecycleManager {
    private val exchange = "dpp.events.test." + UUID.randomUUID()

    override fun start(): Map<String, String> {
        withChannel { it.exchangeDeclare(exchange, "topic", false, false, null) }
        return mapOf(
            "dpp.outbox.rabbitmq.exchange" to exchange,
            "dpp.outbox.rabbitmq.username" to "admin_user",
            "dpp.outbox.rabbitmq.password" to "AdminPassword123",
        )
    }

    override fun stop() {
        withChannel { it.exchangeDelete(exchange) }
    }

    private fun withChannel(action: (Channel) -> Unit) {
        val connection =
            ConnectionFactory()
                .apply {
                    host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                    port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                    username = "admin_user"
                    password = "AdminPassword123"
                }.newConnection()
        try {
            connection.createChannel().use(action)
        } finally {
            connection.close()
        }
    }
}
