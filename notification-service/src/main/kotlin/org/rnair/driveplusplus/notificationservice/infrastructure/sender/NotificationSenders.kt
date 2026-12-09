package org.rnair.driveplusplus.notificationservice.infrastructure.sender

import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.core.models.SendResult
import org.rnair.driveplusplus.notificationservice.core.repository.NotificationSender
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

interface EmailSender {
    fun send(
        to: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult
}

@ApplicationScoped
class LoggingEmailSender : EmailSender {
    @ConfigProperty(name = "dpp.notification.email.record-deliveries", defaultValue = "false")
    var recordDeliveries: Boolean = false

    val delivered: MutableList<LoggedEmail> = CopyOnWriteArrayList()

    override fun send(
        to: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult {
        if (recordDeliveries) delivered += LoggedEmail(to, subject, body)
        return SendResult(true, UUID.randomUUID().toString(), null)
    }
}

data class LoggedEmail(
    val to: String,
    val subject: String?,
    val body: String,
)

class ResendEmailSender(
    private val baseUrl: String,
    private val apiKey: String,
    private val fromAddress: String,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) : EmailSender {
    private val http =
        HttpClient
            .newBuilder()
            .connectTimeout(timeout)
            .build()
    private val json = ObjectMapper()

    init {
        require(baseUrl.isNotBlank()) { "dpp.notification.email.base-url must not be blank" }
        require(apiKey.isNotBlank()) { "dpp.notification.email.api-key must not be blank when provider is resend" }
        require(fromAddress.isNotBlank()) { "dpp.notification.email.from must not be blank when provider is resend" }
    }

    override fun send(
        to: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult {
        val payload =
            json.writeValueAsString(
                mapOf(
                    "from" to fromAddress,
                    "to" to listOf(to),
                    "subject" to (subject ?: ""),
                    "text" to body,
                ),
            )
        val request =
            HttpRequest
                .newBuilder(URI.create("${baseUrl.trimEnd('/')}/emails"))
                .timeout(timeout)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", providerKey.toString())
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build()
        val response =
            try {
                http.send(request, HttpResponse.BodyHandlers.ofString())
            } catch (_: Exception) {
                return SendResult(
                    success = false,
                    providerMessageId = null,
                    error = PROVIDER_UNAVAILABLE,
                    retryable = true,
                )
            }
        val status = response.statusCode()
        return when {
            status in 200..299 -> {
                SendResult(true, readMessageId(response.body()), null)
            }

            status == 408 || status == 429 || status >= 500 -> {
                SendResult(false, null, "$PROVIDER_UNAVAILABLE (HTTP $status)", retryable = true)
            }

            else -> {
                SendResult(false, null, "email provider rejected delivery (HTTP $status)", retryable = false)
            }
        }
    }

    private fun readMessageId(body: String): String? =
        try {
            json
                .readTree(body)
                .path("id")
                .asText("")
                .trim()
                .ifEmpty { null }
        } catch (_: Exception) {
            null
        }

    companion object {
        const val PROVIDER_UNAVAILABLE = "email provider temporarily unavailable"
        val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}

@ApplicationScoped
class SmsSender {
    fun send(
        to: String,
        body: String,
    ): SendResult = SendResult(true, UUID.randomUUID().toString(), null)
}

@ApplicationScoped
class PushSender {
    fun send(
        to: String,
        body: String,
    ): SendResult = SendResult(true, UUID.randomUUID().toString(), null)
}

@ApplicationScoped
class CompositeNotificationSender(
    loggingEmailSender: LoggingEmailSender,
    private val smsSender: SmsSender,
    private val pushSender: PushSender,
    @ConfigProperty(name = "dpp.notification.email.provider", defaultValue = "logging")
    provider: String,
    @ConfigProperty(name = "dpp.notification.email.base-url", defaultValue = "https://api.resend.com")
    baseUrl: String,
    @ConfigProperty(name = "dpp.notification.email.api-key")
    apiKey: Optional<String>,
    @ConfigProperty(name = "dpp.notification.email.from", defaultValue = "no-reply@driveplusplus.local")
    fromAddress: String,
    @ConfigProperty(name = "dpp.notification.email.timeout", defaultValue = "PT5S")
    timeout: Duration,
) : NotificationSender {
    private val emailSender: EmailSender =
        when (provider.trim().lowercase()) {
            "logging" -> loggingEmailSender
            "resend" -> ResendEmailSender(baseUrl.trim(), apiKey.orElse("").trim(), fromAddress.trim(), timeout)
            else -> throw IllegalArgumentException("Unsupported email provider: $provider")
        }

    override fun send(
        channel: NotificationChannel,
        recipient: String,
        subject: String?,
        body: String,
        providerKey: UUID,
    ): SendResult =
        when (channel) {
            NotificationChannel.EMAIL -> emailSender.send(recipient, subject, body, providerKey)
            NotificationChannel.SMS -> smsSender.send(recipient, body)
            NotificationChannel.PUSH -> pushSender.send(recipient, body)
        }
}
