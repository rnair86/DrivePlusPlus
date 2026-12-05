package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.logging.Log
import io.quarkus.narayana.jta.QuarkusTransaction
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Publishes committed outbox rows. Each row is claimed with FOR UPDATE SKIP LOCKED in its own
 * transaction, so concurrent relays never take the same row. Delivery is at least once: a crash
 * after the broker confirms but before the commit repeats the row with the same event ID. A send
 * that times out is abandoned and sent again on a later tick. The connector can lose such a message
 * without any callback, so waiting on it again could block forever.
 * Payloads are never logged.
 */
@ApplicationScoped
class OutboxRelay(
    private val repository: OutboxRepository,
    private val sender: OutboxSender,
    private val objectMapper: ObjectMapper,
    @ConfigProperty(name = "dpp.outbox.relay.confirm-timeout", defaultValue = "10s") private val confirmTimeout: Duration,
    @ConfigProperty(name = "dpp.outbox.relay.batch-size", defaultValue = "50") private val batchSize: Int,
) {
    private enum class Outcome { PUBLISHED, FAILED, EMPTY }

    /** Sends pending rows in order and stops at the first failure. Returns how many were confirmed. */
    @Synchronized
    fun drain(): Int {
        var published = 0
        repeat(batchSize) {
            when (QuarkusTransaction.requiringNew().call { relayNext() }) {
                Outcome.PUBLISHED -> published++
                Outcome.FAILED, Outcome.EMPTY -> return published
            }
        }
        return published
    }

    private fun relayNext(): Outcome {
        val row = repository.claimNext() ?: return Outcome.EMPTY
        val failure = awaitConfirmation(row)
        if (failure == null) {
            repository.markPublished(row.id)
            Log.infof("Outbox event %s (%s) confirmed by broker", row.eventId, row.eventType)
            return Outcome.PUBLISHED
        }
        repository.markFailed(row.id, failure)
        Log.warnf("Outbox event %s (%s) not confirmed: %s", row.eventId, row.eventType, failure)
        return Outcome.FAILED
    }

    /** Returns null when the broker confirmed, otherwise the failure class name. */
    private fun awaitConfirmation(row: OutboxRow): String? =
        try {
            sender.send(toEnvelope(row)).get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS)
            null
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            (e.cause ?: e).javaClass.simpleName
        }

    private fun toEnvelope(row: OutboxRow) =
        EventEnvelope(
            eventId = row.eventId,
            eventType = row.eventType,
            occurredAt = row.occurredAt,
            version = row.version,
            source = row.source,
            correlationId = row.correlationId,
            payload = objectMapper.readValue(row.payloadJson, object : TypeReference<Map<String, Any?>>() {}),
        )
}
