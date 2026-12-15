package org.rnair.driveplusplus.notificationservice.infrastructure.mappers

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import org.rnair.driveplusplus.notificationservice.core.models.NotificationLogEntry
import org.rnair.driveplusplus.notificationservice.core.models.NotificationTemplate
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.NotificationLogJpaEntity
import org.rnair.driveplusplus.notificationservice.infrastructure.entities.TemplateJpaEntity

object NotificationLogMapper {
    private val mapper = ObjectMapper()
    private val valuesType = object : TypeReference<Map<String, String>>() {}

    fun encodeValues(values: Map<String, String>): String = mapper.writeValueAsString(values)

    fun decodeValues(encoded: String?): Map<String, String> = encoded?.let { mapper.readValue(it, valuesType) } ?: emptyMap()

    fun toDomain(entity: NotificationLogJpaEntity) =
        NotificationLogEntry(
            id = entity.id,
            userId = entity.userId,
            sourceEventId = entity.sourceEventId,
            eventType = entity.eventType,
            channel = entity.channel,
            status = entity.status,
            providerMessageId = entity.providerMessageId,
            sentAt = entity.sentAt,
            errorMessage = entity.errorMessage,
            providerKey = entity.providerKey,
            claimedAt = entity.claimedAt,
            nextAttemptAt = entity.nextAttemptAt,
            templateValues = decodeValues(entity.templateValues),
            relevantUntil = entity.relevantUntil,
            firstAttemptAt = entity.firstAttemptAt,
            attemptCount = entity.attemptCount,
            retryBudgetStartedAt = entity.retryBudgetStartedAt,
            appointmentId = entity.appointmentId,
            sourceOccurredAt = entity.sourceOccurredAt,
            testId = entity.testId,
        )

    fun toEntity(entry: NotificationLogEntry) =
        NotificationLogJpaEntity().apply {
            id = entry.id
            userId = entry.userId
            sourceEventId = entry.sourceEventId
            eventType = entry.eventType
            channel = entry.channel
            status = entry.status
            providerMessageId = entry.providerMessageId
            sentAt = entry.sentAt
            errorMessage = entry.errorMessage
            providerKey = entry.providerKey
            claimedAt = entry.claimedAt
            nextAttemptAt = entry.nextAttemptAt
            templateValues = encodeValues(entry.templateValues)
            relevantUntil = entry.relevantUntil
            firstAttemptAt = entry.firstAttemptAt
            attemptCount = entry.attemptCount
            retryBudgetStartedAt = entry.retryBudgetStartedAt
            appointmentId = entry.appointmentId
            sourceOccurredAt = entry.sourceOccurredAt
            testId = entry.testId
        }
}

object TemplateMapper {
    fun toDomain(entity: TemplateJpaEntity) =
        NotificationTemplate(
            id = entity.id,
            eventType = entity.eventType,
            channel = entity.channel,
            subjectTemplate = entity.subjectTemplate,
            bodyTemplate = entity.bodyTemplate,
        )

    fun toEntity(template: NotificationTemplate) =
        TemplateJpaEntity().apply {
            id = template.id
            eventType = template.eventType
            channel = template.channel
            subjectTemplate = template.subjectTemplate
            bodyTemplate = template.bodyTemplate
        }
}
