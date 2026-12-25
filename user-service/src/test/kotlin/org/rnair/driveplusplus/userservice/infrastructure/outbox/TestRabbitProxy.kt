package org.rnair.driveplusplus.userservice.infrastructure.outbox

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * TCP forwarder between the service and the local RabbitMQ. Stopping it drops every connection and
 * refuses new ones, which simulates a broker outage without touching the shared broker.
 * Stalling keeps connections open but forwards nothing, and a delay holds each broker reply back, which
 * simulate a broker that accepts connections but answers late or never.
 * The port is chosen by the test profile and read back from the service configuration, because the
 * profile and the test can be loaded by different class loaders.
 */
object TestRabbitProxy {
    private var server: ServerSocket? = null
    private var acceptor: Thread? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile private var stalled = false

    @Volatile private var replyDelayMs = 0L

    /** Listens on the port, moving there first if the proxy currently listens elsewhere. Resets stall and delay. */
    @Synchronized
    fun start(port: Int) {
        stalled = false
        replyDelayMs = 0
        if (server?.localPort == port) return
        stop()
        val s = ServerSocket()
        s.bind(InetSocketAddress("127.0.0.1", port))
        server = s
        acceptor =
            Thread.ofVirtual().start {
                while (!s.isClosed) {
                    val client = runCatching { s.accept() }.getOrNull() ?: break
                    runCatching { Socket("127.0.0.1", System.getenv("RABBITMQ_PORT")?.toInt() ?: 11672) }
                        .onSuccess { upstream ->
                            sockets += client
                            sockets += upstream
                            Thread.ofVirtual().start { pipe(client, upstream, delayed = false) }
                            Thread.ofVirtual().start { pipe(upstream, client, delayed = true) }
                        }.onFailure { client.close() }
                }
            }
    }

    /**
     * Returns only after the port is free again. Closing the listener does not release the port while the
     * accept loop is still inside accept(), so a rebind straight after close() failed with "Address already in
     * use" about once in 60 restarts on Linux. SO_REUSEADDR does not change that, so waiting for the loop is the fix.
     */
    @Synchronized
    fun stop() {
        server?.close()
        acceptor?.join()
        server = null
        acceptor = null
        // Closed after the accept loop ended, so a connection accepted during stop() cannot be left open
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    /** Existing and new connections stay open but no byte reaches either side. */
    fun stall() {
        stalled = true
    }

    /** Holds every broker reply back by the given time. Zero restores normal forwarding. */
    fun delayReplies(millis: Long) {
        replyDelayMs = millis
    }

    private fun pipe(
        from: Socket,
        to: Socket,
        delayed: Boolean,
    ) {
        runCatching {
            val buffer = ByteArray(8192)
            val input = from.getInputStream()
            val output = to.getOutputStream()
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (stalled) continue
                if (delayed && replyDelayMs > 0) Thread.sleep(replyDelayMs)
                output.write(buffer, 0, n)
                output.flush()
            }
        }
        runCatching { from.close() }
        runCatching { to.close() }
    }
}
