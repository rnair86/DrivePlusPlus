package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.rabbitmq.client.ConnectionFactory
import io.quarkus.test.common.QuarkusTestResource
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
            "quarkus.datasource.jdbc.url" to
                "jdbc:postgresql://$postgresHost:${System.getenv("POSTGRES_PORT") ?: "11432"}/identity?currentSchema=$schema",
            "quarkus.flyway.schemas" to schema,
            "quarkus.flyway.default-schema" to schema,
        )
    }

    override fun stop() {
        execute("drop schema if exists $schema cascade")
    }

    private fun execute(sql: String) =
        DriverManager
            .getConnection(
                "jdbc:postgresql://$postgresHost:${System.getenv("POSTGRES_PORT") ?: "11432"}/identity",
                "identity",
                "identity123",
            ).use {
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
            "dpp.outbox.rabbitmq.exchange" to exchange,
            "dpp.outbox.rabbitmq.username" to "admin_user",
            "dpp.outbox.rabbitmq.password" to "AdminPassword123",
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
            port = System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672
            username = "admin_user"
            password = "AdminPassword123"
        }.newConnection()

/** Applies the disposable schema to every @QuarkusTest, so no test touches the shared identity tables. */
@QuarkusTestResource(value = DisposableSchemaResource::class, restrictToAnnotatedClass = false)
class DisposableSchemaForAllTests

class OutboxRelayTestProfile : QuarkusTestProfile

class OutboxBrokerTestProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        mapOf(
            "dpp.outbox.rabbitmq.host" to "127.0.0.1",
            "dpp.outbox.rabbitmq.port" to ServerSocket(0).use { it.localPort }.toString(),
            "dpp.outbox.relay.confirm-timeout" to "3s",
            // Retry tests drive the relay back to back. Backoff itself is covered by OutboxHardeningTest.
            "dpp.outbox.relay.backoff-base" to "0s",
            "dpp.outbox.relay.backoff-max" to "0s",
        )

    override fun testResources() = listOf(QuarkusTestProfile.TestResourceEntry(DisposableExchangeResource::class.java))
}

/** Enables the service-supplied eligibility check in the application this profile starts. */
class OutboxEligibilityTestProfile : QuarkusTestProfile {
    override fun getEnabledAlternatives(): Set<Class<*>> = setOf(ServiceEligibility::class.java)
}

/**
 * Runs every cleanup step even when an earlier one fails, so a test whose setup stopped halfway still removes
 * its rows. The first failure is rethrown with the later ones attached.
 */
fun runAllCleanups(vararg steps: () -> Unit) {
    var failure: Throwable? = null
    steps.forEach { step ->
        try {
            step()
        } catch (e: Throwable) {
            failure?.addSuppressed(e) ?: run { failure = e }
        }
    }
    failure?.let { throw it }
}
