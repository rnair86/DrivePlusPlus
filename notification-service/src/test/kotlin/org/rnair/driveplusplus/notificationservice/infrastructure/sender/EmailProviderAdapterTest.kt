package org.rnair.driveplusplus.notificationservice.infrastructure.sender

import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.ObjectMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.util.Optional
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class EmailProviderAdapterTest {
    private val json = ObjectMapper()

    @Test
    fun acceptedDeliverySendsExpectedPayloadHeadersAndCapturesProviderMessageId() {
        val capturedAuth = AtomicReference<String>()
        val capturedKey = AtomicReference<String>()
        val capturedMethod = AtomicReference<String>()
        val capturedBody = AtomicReference<String>()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    capturedMethod.set(exchange.requestMethod)
                    capturedAuth.set(exchange.requestHeaders.getFirst("Authorization"))
                    capturedKey.set(exchange.requestHeaders.getFirst("Idempotency-Key"))
                    capturedBody.set(exchange.requestBody.bufferedReader().readText())
                    val response = """{"id":"re_msg_123"}"""
                    exchange.sendResponseHeaders(200, response.length.toLong())
                    exchange.responseBody.use { it.write(response.toByteArray()) }
                }
                start()
            }
        try {
            val providerKey = UUID.randomUUID()
            val sender = resend("http://127.0.0.1:${server.address.port}")

            val result = sender.send("student@example.com", "Test Reminder", "Your test is tomorrow.", providerKey)

            assertTrue(result.success)
            assertFalse(result.retryable)
            assertEquals("re_msg_123", result.providerMessageId)
            assertNull(result.error)
            assertEquals("POST", capturedMethod.get())
            assertEquals("Bearer re_test_secret", capturedAuth.get())
            assertEquals(providerKey.toString(), capturedKey.get())

            val payload = json.readTree(capturedBody.get())
            assertEquals("no-reply@driveplusplus.test", payload.path("from").asText())
            assertEquals(listOf("student@example.com"), payload.path("to").values().map { it.asText() })
            assertEquals("Test Reminder", payload.path("subject").asText())
            assertEquals("Your test is tomorrow.", payload.path("text").asText())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun acceptedDeliveryWithoutProviderIdStillSucceeds() {
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    val response = "{}"
                    exchange.sendResponseHeaders(202, response.length.toLong())
                    exchange.responseBody.use { it.write(response.toByteArray()) }
                }
                start()
            }
        try {
            val result = resend("http://127.0.0.1:${server.address.port}").send("student@example.com", null, "Body", UUID.randomUUID())

            assertTrue(result.success)
            assertNull(result.providerMessageId)
            assertNull(result.error)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun retryingWithTheSameProviderKeyDeduplicatesAtTheProviderEndpoint() {
        val seenKeys = ConcurrentHashMap<String, String>()
        val uniqueDeliveries = AtomicInteger()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    val key = exchange.requestHeaders.getFirst("Idempotency-Key")
                    val messageId =
                        seenKeys.computeIfAbsent(key) {
                            "re_dedup_${uniqueDeliveries.incrementAndGet()}"
                        }
                    val response = """{"id":"$messageId"}"""
                    exchange.sendResponseHeaders(200, response.length.toLong())
                    exchange.responseBody.use { it.write(response.toByteArray()) }
                }
                start()
            }
        try {
            val providerKey = UUID.randomUUID()
            val sender = resend("http://127.0.0.1:${server.address.port}")

            val first = sender.send("student@example.com", "Reminder", "Body", providerKey)
            val second = sender.send("student@example.com", "Reminder", "Body", providerKey)

            assertTrue(first.success)
            assertTrue(second.success)
            assertEquals(first.providerMessageId, second.providerMessageId)
            assertEquals(1, uniqueDeliveries.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun permanentProviderRejectionsAreNonRetryableAndDoNotLeakSecretsOrRecipient() {
        val calls = AtomicInteger()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    val status =
                        when (calls.getAndIncrement()) {
                            0 -> 400
                            1 -> 401
                            else -> 422
                        }
                    val response = """{"message":"rejected student@example.com with re_test_secret"}"""
                    exchange.sendResponseHeaders(status, response.length.toLong())
                    exchange.responseBody.use { it.write(response.toByteArray()) }
                }
                start()
            }
        try {
            val sender = resend("http://127.0.0.1:${server.address.port}")

            repeat(3) {
                val result = sender.send("student@example.com", "Subject", "Body", UUID.randomUUID())
                assertFalse(result.success)
                assertFalse(result.retryable)
                assertNull(result.providerMessageId)
                val error = requireNotNull(result.error)
                assertFalse(error.contains("student@example.com"))
                assertFalse(error.contains("re_test_secret"))
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun temporaryProviderFailuresAreRetryable() {
        val calls = AtomicInteger()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    val status =
                        when (calls.getAndIncrement()) {
                            0 -> 408
                            1 -> 429
                            else -> 503
                        }
                    exchange.sendResponseHeaders(status, -1)
                    exchange.close()
                }
                start()
            }
        try {
            val sender = resend("http://127.0.0.1:${server.address.port}")

            repeat(3) {
                val result = sender.send("student@example.com", "Subject", "Body", UUID.randomUUID())
                assertFalse(result.success)
                assertTrue(result.retryable)
                assertNull(result.providerMessageId)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun timeoutAndRefusedConnectionAreRetryable() {
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/emails") { exchange ->
                    Thread.sleep(2_000)
                    exchange.sendResponseHeaders(200, -1)
                    exchange.close()
                }
                start()
            }
        try {
            val slowSender =
                ResendEmailSender(
                    baseUrl = "http://127.0.0.1:${server.address.port}",
                    apiKey = "re_test_secret",
                    fromAddress = "no-reply@driveplusplus.test",
                    timeout = Duration.ofMillis(300),
                )
            val timedOut = slowSender.send("student@example.com", "Subject", "Body", UUID.randomUUID())
            assertFalse(timedOut.success)
            assertTrue(timedOut.retryable)
        } finally {
            server.stop(0)
        }

        val refused = resend("http://127.0.0.1:1").send("student@example.com", "Subject", "Body", UUID.randomUUID())
        assertFalse(refused.success)
        assertTrue(refused.retryable)
    }

    @Test
    fun compositeSenderSelectsProviderAndRejectsInvalidResendConfig() {
        val loggingComposite =
            CompositeNotificationSender(
                loggingEmailSender = LoggingEmailSender(),
                smsSender = SmsSender(),
                pushSender = PushSender(),
                provider = "logging",
                baseUrl = "https://api.resend.com",
                apiKey = Optional.empty(),
                fromAddress = "no-reply@driveplusplus.test",
                timeout = Duration.ofSeconds(2),
            )
        val stubResult =
            loggingComposite.send(
                NotificationChannel.EMAIL,
                "student@example.com",
                "Subject",
                "Body",
                UUID.randomUUID(),
            )
        assertTrue(stubResult.success)
        assertNotNull(stubResult.providerMessageId)

        assertThrows<IllegalArgumentException> {
            CompositeNotificationSender(
                loggingEmailSender = LoggingEmailSender(),
                smsSender = SmsSender(),
                pushSender = PushSender(),
                provider = "resend",
                baseUrl = "https://api.resend.com",
                apiKey = Optional.empty(),
                fromAddress = "no-reply@driveplusplus.test",
                timeout = Duration.ofSeconds(2),
            )
        }

        assertThrows<IllegalArgumentException> {
            CompositeNotificationSender(
                loggingEmailSender = LoggingEmailSender(),
                smsSender = SmsSender(),
                pushSender = PushSender(),
                provider = "unknown",
                baseUrl = "https://api.resend.com",
                apiKey = Optional.empty(),
                fromAddress = "no-reply@driveplusplus.test",
                timeout = Duration.ofSeconds(2),
            )
        }
    }

    private fun resend(baseUrl: String) =
        ResendEmailSender(
            baseUrl = baseUrl,
            apiKey = "re_test_secret",
            fromAddress = "no-reply@driveplusplus.test",
            timeout = Duration.ofSeconds(2),
        )
}
