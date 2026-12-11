package org.rnair.driveplusplus.appointmentservice.infrastructure.messaging

import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import org.eclipse.microprofile.config.ConfigProvider
import java.sql.DriverManager
import java.util.UUID

/**
 * Gives an HTTP test its own database schema and disposable exchange, so direct-publisher events from
 * API calls never reach the shared `dpp.events` topology and rows never touch the shared database.
 * The test channel uses the broker admin because the service account may not write disposable names.
 * Every object has an undo step, run on stop and on a failed start.
 */
class AppointmentDisposableInfrastructureResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")
    private val undo = ArrayDeque<() -> Unit>()

    override fun start(): Map<String, String> =
        try {
            val url = createSchema()
            createTopology()
            mapOf(
                "quarkus.datasource.jdbc.url" to "$url?currentSchema=$run",
                "mp.messaging.outgoing.dpp-events-out.exchange.name" to run,
                "mp.messaging.outgoing.dpp-events-out.username" to "admin_user",
                "mp.messaging.outgoing.dpp-events-out.password" to "AdminPassword123",
                "test.run" to run,
            )
        } catch (failure: Throwable) {
            runCatching { stop() }.onFailure(failure::addSuppressed)
            throw failure
        }

    override fun stop() {
        val failures = generateSequence { undo.removeLastOrNull() }.mapNotNull { runCatching(it).exceptionOrNull() }.toList()
        val first = failures.firstOrNull() ?: return
        failures.drop(1).forEach(first::addSuppressed)
        throw first
    }

    private fun createSchema(): String {
        val config = ConfigProvider.getConfig()
        val url = config.getValue("quarkus.datasource.jdbc.url", String::class.java).substringBefore('?')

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
        declare({ it.queueDelete("$run.appointment") }) { amqp ->
            amqp.queueDeclare("$run.appointment", true, false, false, null)
            amqp.queueBind("$run.appointment", run, "appointment.#")
        }
    }

    companion object {
        fun publishedEvents(): Long {
            var count = 0L
            withChannel { channel ->
                val run = ConfigProvider.getConfig().getValue("test.run", String::class.java)
                count = channel.queueDeclarePassive("$run.appointment").messageCount.toLong()
            }
            return count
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
}
