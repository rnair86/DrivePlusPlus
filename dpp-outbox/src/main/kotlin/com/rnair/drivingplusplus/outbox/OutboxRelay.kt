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
    private sealed interface Step {
        data object Published : Step

        data object Suppressed : Step

        data object Failed : Step

        data object Empty : Step
    }

    /** Thrown out of the claim transaction to roll it back, carrying what still has to be recorded. */
    private class EvaluationAborted(
        val row: OutboxRow,
        val failure: String,
    ) : RuntimeException(null, null, false, false)

    /** Handles due rows in order and stops at the first failure. Returns how many were confirmed by the broker. */
    @Synchronized
    fun drain(): Int {
        var published = 0
        repeat(batchSize) {
            val step =
                try {
                    QuarkusTransaction.requiringNew().call { relayNext() }
                } catch (aborted: EvaluationAborted) {
                    // The claim transaction is rolled back and its lock released by now
                    recordEvaluationFailure(aborted)
                    return published
                }
            when (step) {
                Step.Published -> published++
                Step.Suppressed -> Unit
                Step.Failed, Step.Empty -> return published
            }
        }
        return published
    }

    private fun relayNext(): Step {
        val row = repository.claimNext() ?: return Step.Empty
        val decision =
            try {
                eligibility.evaluate(row)
            } catch (e: Exception) {
                throw EvaluationAborted(row, (e.cause ?: e).javaClass.simpleName)
            }
        // A database error the service swallowed still leaves the transaction unusable
        if (QuarkusTransaction.isRollbackOnly()) throw EvaluationAborted(row, "RollbackOnly")
        if (decision == Eligibility.SUPPRESS) {
            repository.markSuppressed(row.id)
            Log.infof("Outbox event %s (%s) suppressed by the owning service", row.eventId, row.eventType)
            return Step.Suppressed
        }
        val failure = send(row)
        if (failure != null) {
            repository.markFailed(row.id, failure, backoffBase, backoffMax)
            Log.warnf("Outbox event %s (%s) not confirmed: %s", row.eventId, row.eventType, failure)
            return Step.Failed
        }
        repository.markPublished(row.id)
        Log.infof("Outbox event %s (%s) confirmed by broker", row.eventId, row.eventType)
        return Step.Published
    }

    /**
     * Runs in a new transaction because everything the eligibility check wrote went with the rolled-back claim.
     * The claim lock is gone, so the update skips a row another relay finished meanwhile.
     */
    private fun recordEvaluationFailure(step: EvaluationAborted) {
        QuarkusTransaction.requiringNew().run { repository.markFailed(step.row.id, step.failure, backoffBase, backoffMax) }
        Log.warnf("Outbox event %s (%s) eligibility check failed: %s", step.row.eventId, step.row.eventType, step.failure)
    }

    /** Returns null when the broker confirmed, otherwise the failure class name. */
    private fun send(row: OutboxRow): String? =
        try {
            sender.send(row.toEnvelope(objectMapper)).get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS)
            null
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            (e.cause ?: e).javaClass.simpleName
        }
}
