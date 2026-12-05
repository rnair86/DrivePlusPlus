package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.rabbitmq.client.ConnectionFactory
import java.util.UUID

data class ReceivedMessage(
    val routingKey: String,
    val json: JsonNode,
)

/** Reads from the real broker through a private queue bound to the production exchange. Uses the admin user, not the service. */
class BrokerProbe : AutoCloseable {
    private val mapper = ObjectMapper()
    private val connection =
        ConnectionFactory()
            .apply {
                host = "localhost"
                username = "admin_user"
                password = "AdminPassword123"
            }.newConnection()
    private val channel = connection.createChannel()
    private val queue = channel.queueDeclare("", false, true, true, null).queue

    init {
        channel.queueBind(queue, "dpp.events", "user.#")
    }

    private val received = mutableListOf<ReceivedMessage>()

    /** Collects copies of one event, waiting up to timeoutMs for the first and settleMs for any extras. Other events stay buffered. */
    fun receive(
        eventId: UUID,
        timeoutMs: Long = 10_000,
        settleMs: Long = 1_000,
    ): List<ReceivedMessage> {
        fun copies() = received.filter { it.json["eventId"].asText() == eventId.toString() }
        var deadline = System.currentTimeMillis() + timeoutMs
        if (copies().isNotEmpty()) deadline = System.currentTimeMillis() + settleMs
        while (System.currentTimeMillis() < deadline) {
            val got = channel.basicGet(queue, true)
            if (got == null) {
                Thread.sleep(100)
                continue
            }
            val message = ReceivedMessage(got.envelope.routingKey, mapper.readTree(got.body))
            received += message
            if (message.json["eventId"].asText() == eventId.toString()) deadline = System.currentTimeMillis() + settleMs
        }
        return copies()
    }

    override fun close() {
        runCatching { connection.close() }
    }
}
