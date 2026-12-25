package org.rnair.driveplusplus.appointmentservice.infrastructure.messaging

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * Forwards the outbox sender to the local broker. Cutting it closes every connection and refuses new
 * ones, so the sender that was configured at startup sees a real outage. Restoring it listens on the
 * same port, which is the port that sender already has.
 */
object OutboxBrokerProxy {
    private var port = 0
    private var server: ServerSocket? = null
    private var acceptor: Thread? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()

    @Synchronized
    fun start(): Int {
        if (server?.isClosed == false) return port
        val listen = ServerSocket()
        listen.reuseAddress = true
        listen.bind(InetSocketAddress("127.0.0.1", port))
        port = listen.localPort
        server = listen
        acceptor =
            Thread.ofVirtual().start {
                while (!listen.isClosed) {
                    val client = runCatching { listen.accept() }.getOrNull() ?: break
                    runCatching { Socket(System.getenv("RABBITMQ_HOST") ?: "127.0.0.1", System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672) }
                        .onSuccess { upstream ->
                            sockets += client
                            sockets += upstream
                            Thread.ofVirtual().start { pipe(client, upstream) }
                            Thread.ofVirtual().start { pipe(upstream, client) }
                        }.onFailure { client.close() }
                }
            }
        return port
    }

    /** Drops the listener and every connection. The port is kept so [start] can bind it again. */
    @Synchronized
    fun cut() {
        server?.close()
        acceptor?.join(5_000)
        server = null
        acceptor = null
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    @Synchronized
    fun stop() {
        cut()
        port = 0
    }

    private fun pipe(
        from: Socket,
        to: Socket,
    ) {
        runCatching {
            val buffer = ByteArray(8192)
            val input = from.getInputStream()
            val output = to.getOutputStream()
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                output.flush()
            }
        }
        runCatching { from.close() }
        runCatching { to.close() }
    }
}
