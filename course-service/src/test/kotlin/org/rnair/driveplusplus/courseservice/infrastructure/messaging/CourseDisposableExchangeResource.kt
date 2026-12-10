package org.rnair.driveplusplus.courseservice.infrastructure.messaging

import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import org.eclipse.microprofile.config.ConfigProvider
import java.util.UUID

/**
 * Points the outgoing channel at a disposable exchange, so HTTP tests exercise the real RabbitMQ connector
 * without publishing events that the local payment and notification services consume from the shared
 * `dpp.events` exchange. A queue bound to the exchange records every published event so tests can assert
 * that denied calls publish nothing. The test channel uses the broker admin because the service account
 * may not declare disposable exchanges.
 */
class CourseDisposableExchangeResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")
    private var started = false

    override fun start(): Map<String, String> {
        withChannel { channel ->
            channel.exchangeDeclare(run, "topic", false, false, null)
            channel.queueDeclare(queueName(run), true, false, false, null)
            channel.queueBind(queueName(run), run, "#")
        }
        started = true
        return mapOf(
            "mp.messaging.outgoing.dpp-events-out.exchange.name" to run,
            "mp.messaging.outgoing.dpp-events-out.username" to "admin_user",
            "mp.messaging.outgoing.dpp-events-out.password" to "AdminPassword123",
            "course.test.run" to run,
        )
    }

    override fun stop() {
        if (!started) return
        withChannel { channel ->
            channel.queueDelete(queueName(run))
            channel.exchangeDelete(run)
        }
    }

    companion object {
        fun publishedEvents(): Long {
            var count = 0L
            withChannel { channel ->
                count = channel.queueDeclarePassive(queueName(run())).messageCount.toLong()
            }
            return count
        }

        private fun run() = ConfigProvider.getConfig().getValue("course.test.run", String::class.java)

        private fun queueName(run: String) = "$run.events"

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

    private fun withChannel(action: (Channel) -> Unit) = Companion.withChannel(action)
}
