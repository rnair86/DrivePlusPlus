package org.rnair.driveplusplus.notificationservice.infrastructure.lookup

import com.fasterxml.jackson.databind.ObjectMapper
import io.quarkus.arc.DefaultBean
import jakarta.enterprise.context.ApplicationScoped
import org.eclipse.microprofile.config.inject.ConfigProperty
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.UUID

@DefaultBean
@ApplicationScoped
class HttpRecipientEmailLookup(
    @param:ConfigProperty(name = "dpp.user-service.base-url") private val baseUrl: String,
    @param:ConfigProperty(name = "dpp.notification-client.username") private val username: String,
    @param:ConfigProperty(name = "dpp.notification-client.password") private val password: String,
) : RecipientEmailLookup {
    private val http =
        HttpClient
            .newBuilder()
            .connectTimeout(TIMEOUT)
            .build()
    private val json = ObjectMapper()

    override fun lookup(userId: UUID): EmailLookup {
        val request =
            HttpRequest
                .newBuilder(URI.create("${baseUrl.trimEnd('/')}/internal/recipients/$userId/email"))
                .timeout(TIMEOUT)
                .header("Authorization", "Basic ${credential()}")
                .GET()
                .build()
        val response =
            try {
                http.send(request, HttpResponse.BodyHandlers.ofString())
            } catch (_: Exception) {
                return EmailLookup.Unavailable
            }
        return when (response.statusCode()) {
            200 -> readEmail(response.body())
            404 -> EmailLookup.Missing
            401, 403 -> EmailLookup.Rejected
            else -> EmailLookup.Unavailable
        }
    }

    private fun readEmail(body: String): EmailLookup =
        try {
            val email =
                json
                    .readTree(body)
                    .path("email")
                    .asText("")
                    .trim()
            if (email.isEmpty()) EmailLookup.Missing else EmailLookup.Found(email)
        } catch (_: Exception) {
            EmailLookup.Rejected
        }

    private fun credential(): String = Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}
