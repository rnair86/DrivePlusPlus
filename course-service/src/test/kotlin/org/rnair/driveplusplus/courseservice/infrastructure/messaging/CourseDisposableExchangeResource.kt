package org.rnair.driveplusplus.courseservice.infrastructure.messaging

import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import java.util.UUID

/**
 * Points the outgoing channel at a disposable exchange with no bindings, so HTTP tests exercise the real
 * RabbitMQ connector without publishing events that the local payment and notification services consume
 * from the shared `dpp.events` exchange. The test channel uses the broker admin because the service
 * account may not declare disposable exchanges.
 */
class CourseDisposableExchangeResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")
    private var started = false

    override fun start(): Map<String, String> {
        withChannel { it.exchangeDeclare(run, "topic", false, false, null) }
        started = true
        return mapOf(
            "mp.messaging.outgoing.dpp-events-out.exchange.name" to run,
            "mp.messaging.outgoing.dpp-events-out.username" to "admin_user",
            "mp.messaging.outgoing.dpp-events-out.password" to "AdminPassword123",
        )
    }

    override fun stop() {
        if (!started) return
        withChannel { it.exchangeDelete(run) }
    }

    private fun withChannel(action: (Channel) -> Unit) {
        val factory =
            ConnectionFactory().apply {
                host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }
        factory.newConnection().use { connection -> connection.createChannel().use(action) }
    }
}
