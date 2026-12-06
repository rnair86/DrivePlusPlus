package com.rnair.drivingplusplus.outbox

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.logging.Log
import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Rebuilds the envelope from a stored row. Decimals are read as BigDecimal and kept as a JSON tree,
 * so the relayed number text, scale included, equals the stored one instead of passing through a double.
 */
fun OutboxRow.toEnvelope(objectMapper: ObjectMapper): EventEnvelope<JsonNode> =
    EventEnvelope(
        eventId = eventId,
        eventType = eventType,
        occurredAt = occurredAt,
        version = version,
        source = source,
        correlationId = correlationId,
        payload =
            objectMapper
                .reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .without(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                .readTree(payloadJson),
    )

/**
 * Publishes committed outbox rows. Each row is claimed with FOR UPDATE SKIP LOCKED in its own
 * transaction, so concurrent relays never take the same row. Delivery is at least once: a crash
 * after the broker confirms but before the commit repeats the row with the same event ID. A failed
 * or timed-out send leaves the row pending with a per-row backoff, so later ticks move on to newer rows.
 * That can reorder delivery. The row lock and its database connection are held while the row is
 * being sent; confirm-timeout bounds only the confirmation wait.
 * Payloads are never logged.
 */
@ApplicationScoped
class OutboxRelay(
    private val repository: OutboxRepository,
    private val sender: OutboxSender,
    private val eligibility: OutboxEligibility,
    private val objectMapper: ObjectMapper,
    @ConfigProperty(name = "dpp.outbox.relay.confirm-timeout", defaultValue = "10s") private val confirmTimeout: Duration,
    @ConfigProperty(name = "dpp.outbox.relay.batch-size", defaultValue = "50") private val batchSize: Int,
    @ConfigProperty(name = "dpp.outbox.relay.backoff-base", defaultValue = "2s") private val backoffBase: Duration,
    @ConfigProperty(name = "dpp.outbox.relay.backoff-max", defaultValue = "60s") private val backoffMax: Duration,
) {
    private enum class Outcome { PUBLISHED, SUPPRESSED, FAILED, EMPTY }

    /** Handles due rows in order and stops at the first failure. Returns how many were confirmed by the broker. */
    @Synchronized
    fun drain(): Int {
        var published = 0
        repeat(batchSize) {
            when (QuarkusTransaction.requiringNew().call { relayNext() }) {
                Outcome.PUBLISHED -> published++
                Outcome.SUPPRESSED -> Unit
                Outcome.FAILED, Outcome.EMPTY -> return published
            }
        }
        return published
    }

    private fun relayNext(): Outcome {
        val row = repository.claimNext() ?: return Outcome.EMPTY
        val attempt = attempt(row)
        if (attempt.failure != null) {
            repository.markFailed(row.id, attempt.failure, backoffBase, backoffMax)
            Log.warnf("Outbox event %s (%s) not confirmed: %s", row.eventId, row.eventType, attempt.failure)
            return Outcome.FAILED
        }
        if (attempt.suppressed) {
            repository.markSuppressed(row.id)
            Log.infof("Outbox event %s (%s) suppressed by the owning service", row.eventId, row.eventType)
            return Outcome.SUPPRESSED
        }
        repository.markPublished(row.id)
        Log.infof("Outbox event %s (%s) confirmed by broker", row.eventId, row.eventType)
        return Outcome.PUBLISHED
    }

    private class Attempt(
        val suppressed: Boolean = false,
        /** Failure class name, or null when the event was sent and confirmed or suppressed. */
        val failure: String? = null,
    )

    private fun attempt(row: OutboxRow): Attempt =
        try {
            if (eligibility.evaluate(row) == Eligibility.SUPPRESS) {
                Attempt(suppressed = true)
            } else {
                sender.send(row.toEnvelope(objectMapper)).get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS)
                Attempt()
            }
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            Attempt(failure = (e.cause ?: e).javaClass.simpleName)
        }
}
