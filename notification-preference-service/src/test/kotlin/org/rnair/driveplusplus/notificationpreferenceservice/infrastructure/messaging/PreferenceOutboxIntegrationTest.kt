package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRelayScheduler
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.RabbitMqOutboxSender
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.transaction.Synchronization
import jakarta.transaction.TransactionSynchronizationRegistry
import jakarta.transaction.TransactionalException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.PreferenceUpdatedPayload
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.TogglePreferenceUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.UpsertPreferencesUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.models.NotificationPreference
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository
import org.rnair.driveplusplus.notificationpreferenceservice.web.api.DisposableExchangeResource
import org.rnair.driveplusplus.notificationpreferenceservice.web.api.PreferenceEventProbe
import java.net.ServerSocket
import java.time.Duration
import java.util.Optional
import java.util.UUID

/** Real use-case beans, real JTA, the real outbox table and a real broker exchange. */
@QuarkusTest
@QuarkusTestResource(value = DisposableExchangeResource::class, restrictToAnnotatedClass = true)
class PreferenceOutboxIntegrationTest {
    @Inject
    lateinit var upsert: UpsertPreferencesUseCase

    @Inject
    lateinit var toggle: TogglePreferenceUseCase

    @Inject
    lateinit var repository: NotificationPreferenceRepository

    @Inject
    lateinit var publisher: DomainEventPublisher

    @Inject
    lateinit var registry: TransactionSynchronizationRegistry

    @Inject
    lateinit var entityManager: EntityManager

    @Inject
    lateinit var relay: OutboxRelay

    @Inject
    lateinit var scheduler: OutboxRelayScheduler

    @Inject
    lateinit var outbox: OutboxRepository

    @Inject
    lateinit var mapper: ObjectMapper

    private lateinit var probe: PreferenceEventProbe
    private val user = UUID.randomUUID()
    private val type = NotificationEventType.PAYMENT_DUE
    private val channel = NotificationChannel.EMAIL

    @BeforeEach
    fun setUp() {
        execute("DELETE FROM outbox_events")
        probe = PreferenceEventProbe()
    }

    @AfterEach
    fun tearDown() {
        probe.close()
    }

    @Test
    fun aCommittedBulkEditAndToggleStorePendingEventsWithoutSendingThem() {
        upsert.execute(user, listOf(preference(type, true), preference(NotificationEventType.TEST_REMINDER, false)))
        toggle.execute(user, type, channel, false)

        assertEquals(3L, pending())
        assertTrue(probe.receivePayloads(expected = 0).isEmpty())
    }

    @Test
    fun aFailureOnTheSecondItemRollsBackEveryChangeAndEvent() {
        execute(
            "ALTER TABLE outbox_events ADD CONSTRAINT reject_second_item " +
                "CHECK (payload ->> 'userId' <> '$user' OR payload ->> 'eventType' <> 'TEST_REMINDER')",
        )
        try {
            assertThrows<RuntimeException> {
                upsert.execute(user, listOf(preference(type, true), preference(NotificationEventType.TEST_REMINDER, false)))
            }
        } finally {
            execute("ALTER TABLE outbox_events DROP CONSTRAINT reject_second_item")
        }

        assertNothingStoredOrSent()
    }

    @Test
    fun aCommitTimeFailureLeavesNoChangeAndNoEvent() {
        assertThrows<RuntimeException> {
            QuarkusTransaction.requiringNew().run {
                upsert.execute(user, listOf(preference(type, true)))
                registry.registerInterposedSynchronization(
                    object : Synchronization {
                        override fun beforeCompletion() = throw IllegalStateException("commit-time failure")

                        override fun afterCompletion(status: Int) = Unit
                    },
                )
            }
        }

        assertNothingStoredOrSent()
    }

    @Test
    fun publishingOutsideATransactionFails() {
        assertThrows<TransactionalException> {
            publisher.publish(
                EventEnvelope(
                    eventType = "preference.updated",
                    source = "notification-preference-service",
                    payload = PreferenceUpdatedPayload(user, type.name, channel.name, true, 1),
                ),
            )
        }
    }

    @Test
    fun anEventSurvivesABrokerOutageAndIsRelayedWithTheSameIdentityAndContract() {
        toggle.execute(user, type, channel, false)
        val eventId = single("SELECT event_id FROM outbox_events") as UUID

        val unreachable = senderTo(port = ServerSocket(0).use { it.localPort })
        try {
            val duringOutage =
                OutboxRelay(outbox, unreachable, SendEveryEvent(), mapper, Duration.ofSeconds(3), 50, Duration.ZERO, Duration.ZERO)
            assertEquals(0, duringOutage.drain())
        } finally {
            unreachable.close()
        }
        assertEquals(1L, pending())

        assertEquals(1, relay.drain())

        val message = probe.next()!!
        assertEquals("preference.updated", message.envelope.routingKey)
        assertEquals(2, message.props.deliveryMode)
        assertEquals("application/json", message.props.contentType)
        val json = mapper.readTree(message.body)
        assertEquals(eventId.toString(), json["eventId"].asText())
        assertEquals("preference.updated", json["eventType"].asText())
        assertEquals("notification-preference-service", json["source"].asText())
        val expected = PreferenceUpdatedPayload(user, type.name, channel.name, false, 1)
        assertEquals(mapper.readTree(mapper.writeValueAsString(expected)), json["payload"])
        assertEquals(0L, pending())
    }

    @Test
    fun theScheduledRelayDeliversWithoutAnotherRequest() {
        toggle.execute(user, type, channel, false)

        scheduler.start()
        try {
            assertEquals(1, probe.receivePayloads(expected = 1).size)
        } finally {
            scheduler.stop()
        }
    }

    @Test
    fun anOlderEnableRelayedAfterANewerOptOutCannotReEnable() {
        toggle.execute(user, type, channel, true)
        toggle.execute(user, type, channel, false)
        execute("UPDATE outbox_events SET next_attempt_at = now() + interval '1 hour' WHERE payload ->> 'revision' = '1'")
        relay.drain()
        val received = probe.receivePayloads(expected = 1).map { it.second }.toMutableList()
        execute("UPDATE outbox_events SET next_attempt_at = now() WHERE published_at IS NULL")
        relay.drain()
        received += probe.receivePayloads(expected = 1).map { it.second }

        assertEquals(listOf(2L, 1L), received.map { it["revision"].asLong() })
        val (applied, finalState) = replayThroughConsumerRule(received)
        assertEquals(listOf(true, false), applied)
        assertEquals(false to 2L, finalState)
    }

    private fun assertNothingStoredOrSent() {
        assertTrue(repository.findAllForUser(user).isEmpty())
        assertEquals(0L, pending())
        assertEquals(0, relay.drain())
    }

    private fun pending() = (single("SELECT count(*) FROM outbox_events WHERE published_at IS NULL") as Number).toLong()

    private fun single(sql: String): Any = QuarkusTransaction.requiringNew().call { entityManager.createNativeQuery(sql).singleResult }

    private fun execute(sql: String) {
        QuarkusTransaction.requiringNew().run { entityManager.createNativeQuery(sql).executeUpdate() }
    }

    private fun senderTo(port: Int) =
        RabbitMqOutboxSender(
            "127.0.0.1",
            port,
            "unused",
            "unused",
            "unused",
            Optional.empty(),
            "outage-test",
            Duration.ofSeconds(3),
        )

    // The consumer's statement from PanachePreferenceCacheRepository, run on a temporary table so the
    // producer suite can prove the producer/consumer revision contract without touching another service's data.
    private fun replayThroughConsumerRule(events: List<JsonNode>): Pair<List<Boolean>, Pair<Boolean, Long>> =
        QuarkusTransaction.requiringNew().call {
            entityManager
                .createNativeQuery(
                    """
                    CREATE TEMP TABLE preference_cache (
                        user_id UUID NOT NULL, event_type VARCHAR(50) NOT NULL, channel VARCHAR(10) NOT NULL,
                        enabled BOOLEAN NOT NULL DEFAULT true, revision BIGINT NOT NULL DEFAULT 0,
                        PRIMARY KEY (user_id, event_type, channel)
                    ) ON COMMIT DROP
                    """.trimIndent(),
                ).executeUpdate()
            val applied =
                events.map {
                    entityManager
                        .createNativeQuery(
                            """
                            INSERT INTO preference_cache AS cache (user_id, event_type, channel, enabled, revision)
                            VALUES (?1, ?2, ?3, ?4, ?5)
                            ON CONFLICT (user_id, event_type, channel) DO UPDATE SET
                                enabled = EXCLUDED.enabled,
                                revision = EXCLUDED.revision
                            WHERE EXCLUDED.revision > cache.revision
                               OR (EXCLUDED.revision = 0 AND cache.revision = 0)
                            """.trimIndent(),
                        ).setParameter(1, UUID.fromString(it["userId"].asText()))
                        .setParameter(2, it["eventType"].asText())
                        .setParameter(3, it["channel"].asText())
                        .setParameter(4, it["enabled"].asBoolean())
                        .setParameter(5, it["revision"].asLong())
                        .executeUpdate() == 1
                }
            val row = entityManager.createNativeQuery("SELECT enabled, revision FROM preference_cache").singleResult as Array<*>
            applied to ((row[0] as Boolean) to (row[1] as Number).toLong())
        }

    private fun preference(
        eventType: NotificationEventType,
        enabled: Boolean,
    ) = NotificationPreference(user, eventType, channel, enabled)
}
