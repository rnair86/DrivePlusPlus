package org.rnair.driveplusplus.testservice.infrastructure.messaging

import com.rabbitmq.client.Channel
import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import org.eclipse.microprofile.config.ConfigProvider
import java.sql.DriverManager
import java.util.UUID

/**
 * Own schema and exchange for an HTTP test. The relay publishes committed outbox rows to that exchange,
 * so API calls never reach the shared dpp.events topology and rows never touch the shared database.
 */
class TestDisposableInfrastructureResource : QuarkusTestResourceLifecycleManager {
    private val run = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")
    private val undo = ArrayDeque<() -> Unit>()

    override fun start(): Map<String, String> =
        try {
            val url = createSchema()
            createTopology()
            mapOf(
                "quarkus.datasource.jdbc.url" to "$url?currentSchema=$run",
                "dpp.outbox.relay.enabled" to "true",
                "dpp.outbox.relay.interval" to "200ms",
                "dpp.outbox.rabbitmq.host" to (System.getenv("RABBITMQ_HOST") ?: "localhost"),
                "dpp.outbox.rabbitmq.exchange" to run,
                "dpp.outbox.rabbitmq.username" to "admin_user",
                "dpp.outbox.rabbitmq.password" to "AdminPassword123",
                "quarkus.scheduler.enabled" to "false",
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
            DriverManager.getConnection(url, user, password).use { connection ->
                connection.createStatement().use { statement -> statement.execute(sql) }
            }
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
        declare({ it.queueDelete("$run.tests") }) { amqp ->
            amqp.queueDeclare("$run.tests", true, false, false, null)
            amqp.queueBind("$run.tests", run, "test.#")
        }
    }

    companion object {
        fun publishedEvents(): Long {
            var count = 0L
            withChannel { channel ->
                val name = ConfigProvider.getConfig().getValue("test.run", String::class.java)
                count = channel.queueDeclarePassive("$name.tests").messageCount.toLong()
            }
            return count
        }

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
