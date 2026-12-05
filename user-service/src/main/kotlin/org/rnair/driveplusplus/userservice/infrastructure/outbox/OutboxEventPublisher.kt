package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import java.time.temporal.ChronoUnit

/**
 * Records the event in the caller's transaction. The relay sends it after commit.
 * MANDATORY makes a call outside a transaction fail instead of silently losing atomicity.
 */
@ApplicationScoped
class OutboxEventPublisher(
    private val repository: OutboxRepository,
    private val objectMapper: ObjectMapper,
) : DomainEventPublisher {
    @Transactional(Transactional.TxType.MANDATORY, rollbackOn = [JsonProcessingException::class])
    override fun publish(envelope: EventEnvelope<*>) {
        repository.insert(
            OutboxRow(
                id = 0,
                eventId = envelope.eventId,
                eventType = envelope.eventType,
                // PostgreSQL keeps microseconds, so store what will be sent
                occurredAt = envelope.occurredAt.truncatedTo(ChronoUnit.MICROS),
                version = envelope.version,
                source = envelope.source,
                correlationId = envelope.correlationId,
                payloadJson = objectMapper.writeValueAsString(envelope.payload),
            ),
        )
    }
}
