package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.vertx.core.json.Json
import org.eclipse.microprofile.config.ConfigProvider
import java.util.UUID

/**
 * Points the service's channels at a disposable exchange and queues, bound like local/rabbitmq/definitions.json,
 * so a test crosses the real connector without touching the shared topology. The queues dead-letter only so that
 * a rejected message is visible to the test.
 */
class BrokerTopologyResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp.test." + UUID.randomUUID()
    private val bindings =
        mapOf(
            "user-events" to listOf("user.student.registered"),
            "class-events" to listOf("course.enrollment.created", "payment.overdue"),
            "appointment-events" to listOf("appointment.created"),
            "test-events" to listOf("test.scheduled"),
            "payment-events" to listOf("payment.received"),
            "preference-updates" to listOf("preference.updated"),
        )

    override fun start(): Map<String, String> {
        withChannel { amqp ->
            amqp.exchangeDeclare(run, "topic", false, false, null)
            amqp.queueDeclare("$run.dead", true, false, false, null)
            val deadLetter = mapOf("x-dead-letter-exchange" to "", "x-dead-letter-routing-key" to "$run.dead")
            bindings.forEach { (channel, keys) ->
                amqp.queueDeclare("$run.$channel", true, false, false, deadLetter)
                keys.forEach { amqp.queueBind("$run.$channel", run, it) }
            }
        }
        // The service accounts may not read or write disposable names, so the test channels use the broker admin.
        val prefixes = bindings.keys.map { "mp.messaging.incoming.$it" } + "mp.messaging.outgoing.dpp-events-out"
        return prefixes
            .flatMap { listOf("$it.username" to "admin_user", "$it.password" to "AdminPassword123") }
            .toMap() +
            bindings.keys.associate { "mp.messaging.incoming.$it.queue.name" to "$run.$it" } +
            mapOf("mp.messaging.outgoing.dpp-events-out.exchange.name" to run, "test.broker.run" to run)
    }

    override fun stop() {
        withChannel { amqp ->
            bindings.keys.forEach { amqp.queueDelete("$run.$it") }
            amqp.queueDelete("$run.dead")
            amqp.exchangeDelete(run)
        }
    }

    companion object {
        fun deadLettered(): Long {
            var count = 0L
            withChannel { count = it.messageCount("${run()}.dead") }
            return count
        }

        /** The wire format of the dpp-outbox relay: a raw publish of the JSON-encoded envelope. */
        fun publishAsOutboxRelay(envelope: EventEnvelope<*>) =
            withChannel {
                val properties =
                    AMQP.BasicProperties
                        .Builder()
                        .contentType("application/json")
                        .deliveryMode(2)
                        .build()
                it.basicPublish(run(), envelope.eventType, properties, Json.encode(envelope).toByteArray())
            }

        private fun run() = ConfigProvider.getConfig().getValue("test.broker.run", String::class.java)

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
}
