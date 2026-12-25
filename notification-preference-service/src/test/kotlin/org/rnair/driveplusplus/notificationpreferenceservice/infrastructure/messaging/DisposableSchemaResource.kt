package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.common.QuarkusTestResourceLifecycleManager
import java.sql.DriverManager
import java.util.UUID

private val url = "jdbc:postgresql://${System.getenv(
    "POSTGRES_HOST",
) ?: "localhost"}:${System.getenv("POSTGRES_PORT") ?: "11432"}/preferences"

/**
 * Gives the test run its own PostgreSQL schema. The relay claims the oldest pending row, so tests must never
 * share an outbox table with a developer's running service.
 */
class DisposableSchemaResource : QuarkusTestResourceLifecycleManager {
    private val schema = "dpp_test_" + UUID.randomUUID().toString().replace("-", "")

    override fun start(): Map<String, String> {
        execute("CREATE SCHEMA $schema")
        return mapOf(
            "quarkus.datasource.jdbc.url" to "$url?currentSchema=$schema",
            "quarkus.flyway.schemas" to schema,
            "quarkus.flyway.default-schema" to schema,
        )
    }

    override fun stop() = execute("DROP SCHEMA IF EXISTS $schema CASCADE")

    private fun execute(sql: String) {
        DriverManager.getConnection(url, "preferences", "preferences123").use { it.createStatement().use { s -> s.execute(sql) } }
    }
}

/** Applies the disposable schema to every @QuarkusTest. */
@QuarkusTestResource(value = DisposableSchemaResource::class, restrictToAnnotatedClass = false)
class DisposableSchemaForAllTests
