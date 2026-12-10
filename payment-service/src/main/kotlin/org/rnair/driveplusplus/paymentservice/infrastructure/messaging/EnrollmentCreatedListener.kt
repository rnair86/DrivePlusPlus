package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.reactive.messaging.Incoming
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollmentUseCase
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class EnrollmentCreatedEnvelope(
    val eventId: UUID,
    val eventType: String,
    val occurredAt: Instant,
    val version: String,
    val source: String,
    val correlationId: String? = null,
    val payload: EnrollmentCreatedPayload,
)

@ApplicationScoped
class EnrollmentCreatedListener(
    private val generateInvoiceOnEnrollmentUseCase: GenerateInvoiceOnEnrollmentUseCase,
) {
    private val reader = ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    // Byte array keeps the JSON text. The JSON converter parses numbers as doubles before validation.
    @Incoming("course-enrollment-events")
    @RunOnVirtualThread
    fun onMessage(body: ByteArray) {
        val root = reader.readTree(body)
        val payloadNode = root.get("payload")
        val correlation = root.get("correlationId")
        onMessage(
            EnrollmentCreatedEnvelope(
                eventId = UUID.fromString(root.get("eventId").asText()),
                eventType = root.get("eventType").asText(),
                occurredAt = instant(root.get("occurredAt")),
                version = root.get("version").asText(),
                source = root.get("source").asText(),
                correlationId = if (correlation == null || correlation.isNull) null else correlation.asText(),
                payload =
                    EnrollmentCreatedPayload(
                        enrollmentId = UUID.fromString(payloadNode.get("enrollmentId").asText()),
                        studentId = UUID.fromString(payloadNode.get("studentId").asText()),
                        batchId = UUID.fromString(payloadNode.get("batchId").asText()),
                        courseId = UUID.fromString(payloadNode.get("courseId").asText()),
                        coursePrice = decimal(payloadNode.get("coursePrice")),
                    ),
            ),
        )
    }

    fun onMessage(envelope: EnrollmentCreatedEnvelope) = generateInvoiceOnEnrollmentUseCase.execute(envelope.payload)

    private fun instant(node: JsonNode): Instant = if (node.isTextual) Instant.parse(node.asText()) else Instant.ofEpochMilli(node.asLong())

    private fun decimal(node: JsonNode): BigDecimal = if (node.isNumber) node.decimalValue() else BigDecimal(node.asText())
}
