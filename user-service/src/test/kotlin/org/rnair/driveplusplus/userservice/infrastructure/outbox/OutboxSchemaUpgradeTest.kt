package org.rnair.driveplusplus.userservice.infrastructure.outbox

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Applies the service's real Flyway scripts to throwaway schemas: all of them on an empty schema, and
 * only the DPP-6 pilot scripts (up to V1.1.0) followed by the rest on a schema that already holds rows.
 */
class OutboxSchemaUpgradeTest {
    private val host = System.getenv("POSTGRES_HOST") ?: "localhost"
    private val url = "jdbc:postgresql://$host:${System.getenv("POSTGRES_PORT") ?: "11432"}/identity"
    private val schemas = mutableListOf<String>()

    private val allScripts: List<File> =
        File(javaClass.classLoader.getResource("db/migration")!!.toURI())
            .listFiles { f -> f.name.matches(Regex("""V\d+\.\d+\.\d+__.*\.sql""")) }!!
            .sortedBy { it.name }
    private val pilotScripts = allScripts.filter { it.name < "V1.2.0" }
    private val laterScripts = allScripts - pilotScripts.toSet()

    private fun connection(): Connection = DriverManager.getConnection(url, "identity", "identity123")

    private fun newSchema(): String {
        val schema = "outbox_upgrade_" + UUID.randomUUID().toString().replace("-", "")
        connection().use { it.createStatement().use { s -> s.execute("create schema $schema") } }
        schemas += schema
        return schema
    }

    private fun apply(
        schema: String,
        scripts: List<File>,
    ) = connection().use { c ->
        c.createStatement().use { s ->
            s.execute("set search_path to $schema")
            scripts.forEach { s.execute(it.readText()) }
        }
    }

    @AfterEach
    fun dropSchemas() {
        connection().use { c -> schemas.forEach { c.createStatement().use { s -> s.execute("drop schema if exists $it cascade") } } }
    }

    private fun insertPilotRow(
        schema: String,
        eventId: UUID,
        published: Boolean,
        attempts: Int,
    ) = connection().use { c ->
        c
            .prepareStatement(
                """
                insert into $schema.outbox_events (event_id, event_type, occurred_at, version, source, payload, attempts, published_at)
                values (?, 'user.status.changed', ?, '1.0', 'identity-service', cast('{"n": 1}' as jsonb), ?, ?)
                """.trimIndent(),
            ).use {
                it.setObject(1, eventId)
                it.setObject(2, OffsetDateTime.now())
                it.setInt(3, attempts)
                it.setObject(4, if (published) OffsetDateTime.now() else null)
                it.executeUpdate()
            }
    }

    private fun rows(
        sql: String,
        vararg args: Any,
    ): List<List<Any?>> =
        connection().use { c ->
            c.prepareStatement(sql).use { ps ->
                args.forEachIndexed { i, a -> ps.setObject(i + 1, a) }
                ps.executeQuery().use { rs ->
                    generateSequence { if (rs.next()) (1..rs.metaData.columnCount).map { rs.getObject(it) } else null }.toList()
                }
            }
        }

    private fun columns(schema: String) =
        rows(
            """
            select column_name, data_type, is_nullable, regexp_replace(coalesce(column_default, ''), 'nextval.*', 'seq')
            from information_schema.columns
            where table_schema = ? and table_name = 'outbox_events'
            order by column_name
            """.trimIndent(),
            schema,
        )

    private fun indexes(schema: String) =
        rows(
            """
            select indexname, replace(indexdef, ?, '') from pg_indexes
            where schemaname = ? and tablename = 'outbox_events' and indexname not like '%pkey' and indexname not like '%event_id_key'
            order by indexname
            """.trimIndent(),
            "$schema.",
            schema,
        )

    @Test
    fun theUpgradeScriptIsNotTheOnlyOneAndPilotScriptsComeFirst() {
        assertEquals(listOf("V1.0.0", "V1.1.0"), pilotScripts.map { it.name.substringBefore("__") })
        assertTrue(laterScripts.isNotEmpty() && laterScripts.first().name.startsWith("V1.2.0__Add_outbox_backoff_and_cleanup_indexes"))
    }

    @Test
    fun upgradeKeepsPendingRowsAndEventIdsAndReplacesTheIndexes() {
        val schema = newSchema()
        apply(schema, pilotScripts)
        val pending = List(3) { UUID.randomUUID() }
        val published = UUID.randomUUID()
        pending.forEachIndexed { i, id -> insertPilotRow(schema, id, published = false, attempts = i) }
        insertPilotRow(schema, published, published = true, attempts = 1)
        assertTrue(
            indexes(schema).any {
                it[0] == "idx_outbox_events_pending" && (it[1] as String).contains("(id)")
            },
            "pilot index before the upgrade",
        )

        apply(schema, laterScripts)

        val after =
            rows(
                "select event_id, attempts, published_at is not null, next_attempt_at is not null, suppressed_at from $schema.outbox_events order by id",
            )
        assertEquals(pending + published, after.map { it[0] }, "every row and its stable event ID survives, in order")
        assertEquals(listOf(0, 1, 2, 1), after.map { it[1] })
        assertEquals(listOf(false, false, false, true), after.map { it[2] })
        assertTrue(after.all { it[3] == true && it[4] == null })
        val due =
            rows(
                "select count(*) from $schema.outbox_events where published_at is null and suppressed_at is null and next_attempt_at <= clock_timestamp()",
            )
        assertEquals(3L, due.single().single(), "upgraded pending rows are immediately due")

        val byName = indexes(schema).associate { (it[0] as String) to (it[1] as String) }
        val pendingIndex = byName.getValue("idx_outbox_events_pending")
        assertTrue(pendingIndex.contains("(next_attempt_at, id)"), pendingIndex)
        assertTrue(pendingIndex.contains("published_at IS NULL") && pendingIndex.contains("suppressed_at IS NULL"), pendingIndex)
        assertFalse(pendingIndex.contains("(id)"), "the old pending index definition is gone")
        assertTrue(byName.getValue("idx_outbox_events_published").contains("(published_at)"))
        assertTrue(byName.getValue("idx_outbox_events_suppressed").contains("(suppressed_at)"))
    }

    @Test
    fun freshSchemaAndUpgradedPilotSchemaEndUpIdentical() {
        val upgraded = newSchema()
        apply(upgraded, pilotScripts)
        apply(upgraded, laterScripts)
        val fresh = newSchema()
        apply(fresh, allScripts)

        assertEquals(columns(fresh), columns(upgraded))
        assertEquals(indexes(fresh), indexes(upgraded))
        assertTrue(columns(fresh).any { it[0] == "next_attempt_at" && it[2] == "NO" }, "next_attempt_at is NOT NULL")
    }
}
