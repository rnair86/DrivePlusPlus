package com.rnair.drivingplusplus.outbox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.vertx.core.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class OutboxRowEnvelopeTest {
    private val mapper = ObjectMapper()

    private fun row(payloadJson: String) =
        OutboxRow(
            1,
            UUID.randomUUID(),
            "payment.received",
            Instant.parse("2026-01-02T03:04:05.123456Z"),
            "1.0",
            "payment-service",
            "corr-1",
            payloadJson,
        )

    @Test
    fun decimalsSurviveTheRoundTripAndTheWireSerializer() {
        val payload =
            mapOf(
                "amount" to BigDecimal("0.1234567890123456789"),
                "lines" to listOf(mapOf("tax" to BigDecimal("99999999999999999999.000000001"), "total" to BigDecimal("2.50"))),
                "count" to 2,
            )
        val stored = mapper.writeValueAsString(payload)
        val row = row(stored)

        val wire = Json.encode(row.toEnvelope(mapper))

        assertTrue(wire.contains("0.1234567890123456789"), wire)
        assertTrue(wire.contains("99999999999999999999.000000001"), wire)
        assertTrue(wire.contains("2.50"), "trailing zeros are not stripped: $wire")
        val original =
            Json.encode(
                EventEnvelope(row.eventId, row.eventType, row.occurredAt, row.version, row.source, row.correlationId, payload),
            )
        val reader = mapper.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
        assertEquals(reader.readTree(original), reader.readTree(wire), "same JSON as serializing the original typed envelope")
    }

    @Test
    fun anUntypedMapWouldHaveRoundedTheSameValue() {
        val stored = """{"amount":0.1234567890123456789}"""

        @Suppress("UNCHECKED_CAST")
        val viaMap = mapper.readValue(stored, Map::class.java) as Map<String, Any?>

        assertTrue(viaMap["amount"] is Double, "the pilot's Map<String, Any?> decoding turns decimals into doubles")
        assertTrue(Json.encode(viaMap).contains("0.12345678901234568"), "and the digits are lost")
    }

    @Test
    fun envelopeMetadataComesFromTheRow() {
        val row = row("""{"a":1}""")

        val envelope = row.toEnvelope(mapper)

        assertEquals(row.eventId, envelope.eventId)
        assertEquals(row.occurredAt, envelope.occurredAt)
        assertEquals("corr-1", envelope.correlationId)
        assertEquals("payment-service", envelope.source)
    }

    @Test
    fun beansAreOpenSoAServiceTestCanSubclassTheRepository() {
        assertTrue(!Modifier.isFinal(OutboxRepository::class.java.modifiers))
        assertTrue(!Modifier.isFinal(OutboxRepository::class.java.getMethod("markPublished", Long::class.javaPrimitiveType).modifiers))
    }
}
