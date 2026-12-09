package org.rnair.driveplusplus.notificationservice.infrastructure.lookup

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class RecipientEmailLookupTest {
    @Test
    fun foundMissingAndUpstreamFailuresStayClassified() {
        val userId = UUID.fromString("00000000-0000-0000-0000-00000000e101")
        val calls = AtomicInteger()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/internal/recipients/$userId/email") { exchange ->
                    val (status, body) =
                        when (calls.getAndIncrement()) {
                            0 -> 200 to """{"email":"current@example.com"}"""
                            1 -> 404 to ""
                            2 -> 503 to ""
                            3 -> 401 to ""
                            else -> 200 to "not-json"
                        }
                    exchange.sendResponseHeaders(status, body.length.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                start()
            }
        try {
            val lookup = client("http://127.0.0.1:${server.address.port}")

            assertEquals(EmailLookup.Found("current@example.com"), lookup.lookup(userId))
            assertEquals(EmailLookup.Missing, lookup.lookup(userId))
            assertEquals(EmailLookup.Unavailable, lookup.lookup(userId))
            assertEquals(EmailLookup.Rejected, lookup.lookup(userId))
            assertEquals(EmailLookup.Rejected, lookup.lookup(userId))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aTimeoutIsUnavailable() {
        val userId = UUID.randomUUID()
        val server =
            HttpServer.create(InetSocketAddress(0), 0).apply {
                createContext("/") { exchange ->
                    Thread.sleep(5_000)
                    exchange.sendResponseHeaders(200, 0)
                    exchange.close()
                }
                start()
            }
        try {
            val lookup =
                HttpRecipientEmailLookup(
                    "http://127.0.0.1:${server.address.port}",
                    "notification-service",
                    "secret",
                )
            val started = System.nanoTime()
            assertEquals(EmailLookup.Unavailable, lookup.lookup(userId))
            assertEquals(true, System.nanoTime() - started < 5_000_000_000)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aRefusedConnectionIsUnavailable() {
        val lookup = client("http://127.0.0.1:1")

        assertEquals(EmailLookup.Unavailable, lookup.lookup(UUID.randomUUID()))
    }

    private fun client(baseUrl: String) = HttpRecipientEmailLookup(baseUrl, "notification-service", "secret")
}
