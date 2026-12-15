package org.rnair.driveplusplus.notificationservice.infrastructure.messaging

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.JsonNodeFactory
import io.smallrye.common.annotation.RunOnVirtualThread
import io.vertx.core.json.JsonObject
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.reactive.messaging.Incoming
import org.rnair.driveplusplus.notificationservice.application.usecase.ProcessDomainEventUseCase
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class DomainEventEnvelope(
    val eventId: UUID,
    val eventType: String,
    val occurredAt: Instant,
    val version: String,
    val source: String,
    val correlationId: String? = null,
    val payload: JsonNode = JsonNodeFactory.instance.objectNode(),
)

@ApplicationScoped
class DomainEventListener(
    private val processDomainEventUseCase: ProcessDomainEventUseCase,
    private val schoolZone: ZoneId,
) {
    @Incoming("user-events")
    @RunOnVirtualThread
    fun onUserEvent(message: JsonObject) = dispatch(decode(message))

    @Incoming("class-events")
    @RunOnVirtualThread
    fun onClassEvent(message: JsonObject) = dispatch(decode(message))

    @Incoming("appointment-events")
    @RunOnVirtualThread
    fun onAppointmentEvent(message: JsonObject) = dispatch(decode(message))

    @Incoming("test-events")
    @RunOnVirtualThread
    fun onTestEvent(message: JsonObject) = dispatch(decode(message))

    @Incoming("payment-events")
    @RunOnVirtualThread
    fun onPaymentEvent(message: JsonObject) = dispatch(decode(message))

    private fun decode(message: JsonObject) = message.mapTo(DomainEventEnvelope::class.java)

    fun dispatch(envelope: DomainEventEnvelope) {
        if (envelope.eventType == "appointment.rescheduled") {
            DomainEventMapping.supersededAppointment(envelope.payload)?.let { (appointmentId, oldStart, supersededReminderEventId) ->
                processDomainEventUseCase.expireDeferredAppointmentReminder(
                    appointmentId,
                    oldStart,
                    envelope.occurredAt,
                    supersededReminderEventId,
                )
            }
            return
        }
        if (envelope.eventType == "test.rescheduled") {
            DomainEventMapping.supersededTest(envelope.payload)?.let { (testId, oldTime, supersededReminderEventId) ->
                processDomainEventUseCase.expireDeferredTestReminder(
                    testId,
                    oldTime,
                    envelope.occurredAt,
                    supersededReminderEventId,
                )
            }
            return
        }
        val mapped = DomainEventMapping.map(envelope.eventType, envelope.payload) ?: return
        processDomainEventUseCase.execute(
            envelope.eventId,
            mapped.first,
            mapped.second,
            DomainEventMapping.templateValues(envelope.eventType, envelope.payload),
            DomainEventMapping.relevantUntil(envelope.eventType, envelope.payload, schoolZone),
            DomainEventMapping.appointmentId(envelope.eventType, envelope.payload),
            testId = DomainEventMapping.testId(envelope.eventType, envelope.payload),
            sourceOccurredAt = envelope.occurredAt,
        )
    }
}
