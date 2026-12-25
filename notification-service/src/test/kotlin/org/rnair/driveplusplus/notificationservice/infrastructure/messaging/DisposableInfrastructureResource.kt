package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.vertx.core.json.Json
import org.eclipse.microprofile.config.ConfigProvider
import java.sql.DriverManager
import java.util.UUID

/**
 * Gives a broker test its own database schema, exchange and queues, so it crosses the real connector without
 * touching local data or the shared topology. Queues are bound like local/rabbitmq/definitions.json and
 * dead-letter only so that a rejected message is visible. Every object has an undo step, run on stop and
 * on a failed start.
 */
class DisposableInfrastructureResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")
    private val bindings =
        mapOf(
            "user-events" to listOf("user.student.registered"),
            // payment.overdue stays as a mapped type on this queue. The class.session keys are the real roster events.
            "class-events" to
                listOf(
                    "course.enrollment.created",
                    "payment.overdue",
                    "class.session.scheduled",
                    "class.session.rescheduled",
                    "class.session.cancelled",
                ),
            "appointment-events" to listOf("appointment.created"),
            "test-events" to listOf("test.scheduled"),
            "payment-events" to listOf("payment.received"),
            "preference-updates" to listOf("preference.updated"),
        )
    private val undo = ArrayDeque<() -> Unit>()

    override fun start(): Map<String, String> =
        try {
            val url = createSchema()
            createTopology()
            // The service accounts may not read or write disposable names, so the test channels use the broker admin.
            val prefixes = bindings.keys.map { "mp.messaging.incoming.$it" } + "mp.messaging.outgoing.dpp-events-out"
            prefixes
                .flatMap { listOf("$it.username" to "admin_user", "$it.password" to "AdminPassword123") }
                .toMap() +
                bindings.keys.associate { "mp.messaging.incoming.$it.queue.name" to "$run.$it" } +
                mapOf(
                    "mp.messaging.outgoing.dpp-events-out.exchange.name" to run,
                    "quarkus.datasource.jdbc.url" to "$url?currentSchema=$run",
                    "test.run" to run,
                )
        } catch (failure: Throwable) {
            runCatching { stop() }.onFailure(failure::addSuppressed)
            throw failure
        }

    /** Runs every undo step even when one fails, then reports the failures. */
    override fun stop() {
        val failures = generateSequence { undo.removeLastOrNull() }.mapNotNull { runCatching(it).exceptionOrNull() }.toList()
        val first = failures.firstOrNull() ?: return
        failures.drop(1).forEach(first::addSuppressed)
        throw first
    }

    private fun createSchema(): String {
        val config = ConfigProvider.getConfig()
        val url = config.getValue("quarkus.datasource.jdbc.url", String::class.java)

        fun execute(sql: String) {
            val user = config.getValue("quarkus.datasource.username", String::class.java)
            val password = config.getValue("quarkus.datasource.password", String::class.java)
            DriverManager.getConnection(url, user, password).use { it.createStatement().use { statement -> statement.execute(sql) } }
        }
        undo.addLast { execute("DROP SCHEMA IF EXISTS $run CASCADE") }
        execute("CREATE SCHEMA $run")
        return url
    }

    private fun createTopology() {
        fun declare(
            delete: (Channel) -> Unit,
            create: (Channel) -> Unit,
        ) {
            undo.addLast { withChannel(delete) }
            withChannel(create)
        }
        declare({ it.exchangeDelete(run) }) { it.exchangeDeclare(run, "topic", false, false, null) }
        declare({ it.queueDelete("$run.dead") }) { it.queueDeclare("$run.dead", true, false, false, null) }
        val deadLetter = mapOf("x-dead-letter-exchange" to "", "x-dead-letter-routing-key" to "$run.dead")
        bindings.forEach { (channel, keys) ->
            declare({ it.queueDelete("$run.$channel") }) { amqp ->
                amqp.queueDeclare("$run.$channel", true, false, false, deadLetter)
                keys.forEach { amqp.queueBind("$run.$channel", run, it) }
            }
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

        fun publishRawAsOutboxRelay(
            eventType: String,
            body: ByteArray,
        ) = withChannel {
            val properties =
                AMQP.BasicProperties
                    .Builder()
                    .contentType("application/json")
                    .deliveryMode(2)
                    .build()
            it.basicPublish(run(), eventType, properties, body)
        }

        private fun run() = ConfigProvider.getConfig().getValue("test.run", String::class.java)

        private fun withChannel(action: (Channel) -> Unit) {
            val factory =
                ConnectionFactory().apply {
                    host = System.getenv("RABBITMQ_HOST") ?: "localhost"
                    port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
                    username = "admin_user"
                    password = "AdminPassword123"
                }
            factory.newConnection().use { connection -> connection.createChannel().use(action) }
        }
    }
}
