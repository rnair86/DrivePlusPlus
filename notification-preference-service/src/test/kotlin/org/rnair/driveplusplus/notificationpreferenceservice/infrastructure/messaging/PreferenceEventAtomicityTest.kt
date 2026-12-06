package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.fasterxml.jackson.databind.JsonNode
import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import com.rnair.drivingplusplus.commons.notification.NotificationChannel
import com.rnair.drivingplusplus.commons.notification.NotificationEventType
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import jakarta.transaction.Status
import jakarta.transaction.Synchronization
import jakarta.transaction.TransactionSynchronizationRegistry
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
import java.util.UUID

/** Real use-case beans, the real publisher, real JTA and a real broker exchange. */
@QuarkusTest
@QuarkusTestResource(value = DisposableExchangeResource::class, restrictToAnnotatedClass = true)
class PreferenceEventAtomicityTest {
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

    private val users = mutableListOf<UUID>()
    private lateinit var probe: PreferenceEventProbe
    private val type = NotificationEventType.PAYMENT_DUE
    private val channel = NotificationChannel.EMAIL

    @BeforeEach
    fun openProbe() {
        probe = PreferenceEventProbe()
    }

    @AfterEach
    fun cleanup() {
        probe.close()
        QuarkusTransaction.requiringNew().run {
            users.forEach {
                entityManager
                    .createNativeQuery(
                        "DELETE FROM notification_preferences WHERE user_id = ?1",
                    ).setParameter(1, it)
                    .executeUpdate()
            }
        }
    }

    @Test
    fun aRolledBackMultiItemWriteEmitsNothingAndStoresNothing() {
        val user = newUser()

        assertThrows<IllegalStateException> {
            QuarkusTransaction.requiringNew().run {
                upsert.execute(
                    user,
                    listOf(preference(user, type, enabled = true), preference(user, NotificationEventType.TEST_REMINDER, enabled = false)),
                )
                throw IllegalStateException("rollback after both items were written")
            }
        }

        assertTrue(probe.receivePayloads(expected = 0).isEmpty())
        assertTrue(repository.findAllForUser(user).isEmpty())
    }

    @Test
    fun aCommitTimeFailureEmitsNothingAndStoresNothing() {
        val user = newUser()

        assertThrows<RuntimeException> {
            QuarkusTransaction.requiringNew().run {
                upsert.execute(user, listOf(preference(user, type, enabled = true)))
                registry.registerInterposedSynchronization(
                    object : Synchronization {
                        override fun beforeCompletion() = throw IllegalStateException("commit-time failure")

                        override fun afterCompletion(status: Int) = Unit
                    },
                )
            }
        }

        assertTrue(probe.receivePayloads(expected = 0).isEmpty())
        assertTrue(repository.findAllForUser(user).isEmpty())
    }

    @Test
    fun aTransactionMarkedRollbackOnlyBeforeTheWriteEmitsNothingAndStoresNothing() {
        val user = newUser()

        runCatching {
            QuarkusTransaction.requiringNew().run {
                registry.transactionStatus.let { assertEquals(Status.STATUS_ACTIVE, it) }
                registry.setRollbackOnly()
                toggle.execute(user, type, channel, false)
                upsert.execute(user, listOf(preference(user, type, enabled = false)))
            }
        }

        assertTrue(probe.receivePayloads(expected = 0).isEmpty(), "an event escaped from a rollback-only transaction")
        assertTrue(repository.findAllForUser(user).isEmpty())
    }

    @Test
    fun aPublisherCallInARollbackOnlyTransactionSendsNothing() {
        val user = newUser()

        runCatching {
            QuarkusTransaction.requiringNew().run {
                registry.setRollbackOnly()
                assertEquals(Status.STATUS_MARKED_ROLLBACK, registry.transactionStatus)
                publisher.publish(
                    EventEnvelope(
                        eventType = "preference.updated",
                        source = "notification-preference-service",
                        payload = PreferenceUpdatedPayload(user, type.name, channel.name, false, 1),
                    ),
                )
            }
        }

        assertTrue(probe.receivePayloads(expected = 0).isEmpty(), "an event escaped from a rollback-only transaction")
    }

    @Test
    fun outsideAnyTransactionTheEventIsSentDirectly() {
        val user = newUser()

        publisher.publish(
            EventEnvelope(
                eventType = "preference.updated",
                source = "notification-preference-service",
                payload = PreferenceUpdatedPayload(user, type.name, channel.name, true, 1),
            ),
        )

        assertEquals(1, probe.receivePayloads(expected = 1).size)
    }

    @Test
    fun nothingIsSentBeforeCommitAndEveryItemIsSentInOrderAfterIt() {
        val user = newUser()

        QuarkusTransaction.requiringNew().run {
            upsert.execute(
                user,
                listOf(preference(user, type, enabled = true), preference(user, NotificationEventType.TEST_REMINDER, enabled = false)),
            )
            assertTrue(probe.receivePayloads(expected = 0, settleMs = 1_000).isEmpty(), "event escaped before commit")
        }

        val events = probe.receivePayloads(expected = 2).map { it.second }
        assertEquals(listOf("PAYMENT_DUE", "TEST_REMINDER"), events.map { it["eventType"].asText() })
        assertEquals(listOf(true, false), events.map { it["enabled"].asBoolean() })
        assertEquals(listOf(1L, 1L), events.map { it["revision"].asLong() })
    }

    @Test
    fun aCommittedOptOutAfterARolledBackEnableIsAcceptedByTheConsumerRule() {
        val user = newUser()
        QuarkusTransaction.requiringNew().run { toggle.execute(user, type, channel, false) }
        val received = probe.receivePayloads(expected = 1).map { it.second }.toMutableList()

        assertThrows<IllegalStateException> {
            QuarkusTransaction.requiringNew().run {
                toggle.execute(user, type, channel, true)
                throw IllegalStateException("rolled back enable")
            }
        }
        assertTrue(probe.receivePayloads(expected = 0).isEmpty(), "the rolled-back enable escaped")

        QuarkusTransaction.requiringNew().run { toggle.execute(user, type, channel, false) }
        received += probe.receivePayloads(expected = 1).map { it.second }

        assertEquals(listOf(1L, 2L), received.map { it["revision"].asLong() })
        assertEquals(listOf(false, false), received.map { it["enabled"].asBoolean() })
        val stored = QuarkusTransaction.requiringNew().call { repository.findOne(user, type, channel) }!!
        assertEquals(2L, stored.revision)
        assertEquals(false, stored.enabled)
        val (applied, finalState) = replayThroughConsumerRule(received)
        assertEquals(listOf(true, true), applied)
        assertEquals(false to 2L, finalState)
    }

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

    private fun newUser(): UUID = UUID.randomUUID().also { users += it }

    private fun preference(
        user: UUID,
        eventType: NotificationEventType,
        enabled: Boolean,
    ) = NotificationPreference(user, eventType, channel, enabled)
}
