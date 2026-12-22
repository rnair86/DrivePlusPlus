package com.rnair.drivingplusplus.outbox

import com.rabbitmq.client.AMQP
import com.rabbitmq.client.Channel
import com.rabbitmq.client.Connection
import com.rabbitmq.client.ConnectionFactory
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.vertx.core.json.Json
import jakarta.annotation.PreDestroy
import jakarta.inject.Singleton
import org.eclipse.microprofile.config.inject.ConfigProperty
import java.time.Duration
import java.util.Optional
import java.util.concurrent.CompletableFuture

/**
 * Publishes one event at a time on a confirm-mode channel and returns only after the broker confirmed it.
 * The confirm timeout bounds the confirmation wait only. Connect, handshake, channel setup, the channel close
 * that follows a confirm timeout (channel RPC timeout, set to the confirm timeout) and the connection close are separate waits, so a
 * send can take several times the confirm timeout, and a write blocked on a full socket has no bound here.
 * After any failure the connection is closed and discarded, so the next attempt connects from scratch and the
 * client holds no buffered copy. A failed or timed-out send may still have reached the broker, so a retry can
 * duplicate it; consumers must be idempotent.
 * The SmallRye emitter cannot be used here: it caches a failed first connection for good and buffers
 * abandoned sends that arrive after recovery.
 */
@Singleton
class RabbitMqOutboxSender(
    @ConfigProperty(name = "dpp.outbox.rabbitmq.host") host: String,
    @ConfigProperty(name = "dpp.outbox.rabbitmq.port") port: Int,
    @ConfigProperty(name = "dpp.outbox.rabbitmq.username") username: String,
    @ConfigProperty(name = "dpp.outbox.rabbitmq.password") password: String,
    @ConfigProperty(name = "dpp.outbox.rabbitmq.exchange") private val exchange: String,
    // @ConfigProperty defaults are not expression-expanded, so the application-name fallback is built below
    @ConfigProperty(name = "dpp.outbox.rabbitmq.client-name") configuredClientName: Optional<String>,
    @ConfigProperty(name = "quarkus.application.name", defaultValue = "dpp-outbox") applicationName: String,
    @ConfigProperty(name = "dpp.outbox.relay.confirm-timeout", defaultValue = "10s") confirmTimeout: Duration,
) : OutboxSender {
    private val clientName = configuredClientName.orElse("$applicationName-outbox")
    private val confirmTimeoutMillis = confirmTimeout.toMillis()
    private val factory =
        ConnectionFactory().apply {
            this.host = host
            this.port = port
            this.username = username
            this.password = password
            connectionTimeout = confirmTimeoutMillis.toInt()
            handshakeTimeout = confirmTimeoutMillis.toInt()
            channelRpcTimeout = confirmTimeoutMillis.toInt()
            isAutomaticRecoveryEnabled = false
            isTopologyRecoveryEnabled = false
        }
    private val properties: AMQP.BasicProperties =
        AMQP.BasicProperties
            .Builder()
            .contentType("application/json")
            .deliveryMode(PERSISTENT)
            .build()

    private var connection: Connection? = null
    private var channel: Channel? = null

    @Synchronized
    override fun send(envelope: EventEnvelope<*>): CompletableFuture<Void> =
        try {
            val ch = openChannel()
            ch.basicPublish(exchange, envelope.eventType, properties, Json.encode(envelope).toByteArray())
            ch.waitForConfirmsOrDie(confirmTimeoutMillis)
            CompletableFuture.completedFuture(null)
        } catch (e: Exception) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            retire()
            CompletableFuture.failedFuture(e)
        }

    private fun openChannel(): Channel {
        channel?.takeIf { it.isOpen }?.let { return it }
        retire()
        val opened = factory.newConnection(clientName)
        connection = opened
        return opened.createChannel().also {
            it.confirmSelect()
            channel = it
        }
    }

    private fun retire() {
        runCatching { connection?.close(1000) }
        connection = null
        channel = null
    }

    @PreDestroy
    @Synchronized
    fun close() = retire()

    private companion object {
        const val PERSISTENT = 2
    }
}
