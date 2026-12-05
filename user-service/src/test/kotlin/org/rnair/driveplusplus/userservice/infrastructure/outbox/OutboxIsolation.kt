package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import io.quarkus.test.junit.QuarkusTestProfile
import java.net.ServerSocket
import java.sql.DriverManager
import java.util.UUID

private val postgresHost = System.getenv("POSTGRES_HOST") ?: "localhost"

/**
 * Gives a test profile its own PostgreSQL schema inside the shared identity database. Flyway migrates it
 * at application start and it is dropped on stop. The relay claims the oldest pending row, so tests that
 * drive it must never share a table with other tests or with a developer's running service.
 */
class DisposableSchemaResource : QuarkusTestResourceLifecycleManager {
    private val schema = "outbox_test_" + UUID.randomUUID().toString().replace("-", "")

    override fun start(): Map<String, String> {
        execute("create schema $schema")
        return mapOf(
            "quarkus.datasource.jdbc.url" to "jdbc:postgresql://$postgresHost:5432/identity?currentSchema=$schema",
            "quarkus.flyway.schemas" to schema,
            "quarkus.flyway.default-schema" to schema,
        )
    }

    override fun stop() {
        execute("drop schema if exists $schema cascade")
    }

    private fun execute(sql: String) =
        DriverManager.getConnection("jdbc:postgresql://$postgresHost:5432/identity", "identity", "identity123").use {
            it.createStatement().use { s -> s.execute(sql) }
        }
}

/**
 * Declares a throwaway topic exchange and points the service's outgoing channel at it, so relayed test
 * events never reach dpp.events and its durable consumer queues. The service user may only write to
 * dpp.events, so the test channel authenticates as the broker admin, as BrokerProbe does.
 */
class DisposableExchangeResource : QuarkusTestResourceLifecycleManager {
    private val exchange = "dpp.events.test." + UUID.randomUUID()

    override fun start(): Map<String, String> {
        withChannel { it.exchangeDeclare(exchange, "topic", false, false, null) }
        return mapOf(
            "mp.messaging.outgoing.dpp-events-out.exchange.name" to exchange,
            "mp.messaging.outgoing.dpp-events-out.username" to "admin_user",
            "mp.messaging.outgoing.dpp-events-out.password" to "AdminPassword123",
        )
    }

    override fun stop() {
        withChannel { it.exchangeDelete(exchange) }
    }

    private fun withChannel(action: (com.rabbitmq.client.Channel) -> Unit) {
        val connection = brokerAdminConnection()
        try {
            connection.createChannel().use(action)
        } finally {
            connection.close()
        }
    }
}

fun brokerAdminConnection() =
    ConnectionFactory()
        .apply {
            host = "localhost"
            username = "admin_user"
            password = "AdminPassword123"
        }.newConnection()

class OutboxSchemaTestProfile : QuarkusTestProfile {
    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(DisposableSchemaResource::class.java))
}

class OutboxBrokerTestProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        mapOf(
            "mp.messaging.outgoing.dpp-events-out.host" to "127.0.0.1",
            "mp.messaging.outgoing.dpp-events-out.port" to ServerSocket(0).use { it.localPort }.toString(),
            "mp.messaging.outgoing.dpp-events-out.reconnect-interval" to "1",
            "mp.messaging.outgoing.dpp-events-out.network-recovery-interval" to "500",
            "dpp.outbox.relay.confirm-timeout" to "3s",
        )

    override fun testResources() =
        listOf(
            QuarkusTestProfile.TestResourceEntry(DisposableSchemaResource::class.java),
            QuarkusTestProfile.TestResourceEntry(DisposableExchangeResource::class.java),
        )
}
