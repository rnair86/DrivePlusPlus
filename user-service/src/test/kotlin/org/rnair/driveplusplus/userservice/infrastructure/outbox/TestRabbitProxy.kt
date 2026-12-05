package org.rnair.driveplusplus.userservice.infrastructure.outbox

import io.quarkus.test.junit.QuarkusTestProfile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * TCP forwarder between the service and the local RabbitMQ. Stopping it drops every connection and
 * refuses new ones, which simulates a broker outage without touching the shared broker.
 * The port is chosen by the test profile and read back from the service configuration, because the
 * profile and the test can be loaded by different class loaders.
 */
object TestRabbitProxy {
    private var server: ServerSocket? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun start(port: Int) {
        if (server != null) return
        val s = ServerSocket()
        s.bind(InetSocketAddress("127.0.0.1", port))
        server = s
        Thread.ofVirtual().start {
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                runCatching { Socket("127.0.0.1", 5672) }
                    .onSuccess { upstream ->
                        sockets += client
                        sockets += upstream
                        Thread.ofVirtual().start { pipe(client, upstream) }
                        Thread.ofVirtual().start { pipe(upstream, client) }
                    }.onFailure { client.close() }
            }
        }
    }

    @Synchronized
    fun stop() {
        server?.close()
        server = null
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    private fun pipe(
        from: Socket,
        to: Socket,
    ) {
        runCatching { from.getInputStream().transferTo(to.getOutputStream()) }
        runCatching { from.close() }
        runCatching { to.close() }
    }
}

class OutboxBrokerTestProfile : QuarkusTestProfile {
    override fun getConfigOverrides(): Map<String, String> =
        mapOf(
            "mp.messaging.outgoing.dpp-events-out.host" to "127.0.0.1",
            "mp.messaging.outgoing.dpp-events-out.port" to ServerSocket(0).use { it.localPort }.toString(),
            "mp.messaging.outgoing.dpp-events-out.reconnect-interval" to "1",
            "mp.messaging.outgoing.dpp-events-out.network-recovery-interval" to "500",
            "dpp.outbox.relay.confirm-timeout" to "3s",
        )
}
