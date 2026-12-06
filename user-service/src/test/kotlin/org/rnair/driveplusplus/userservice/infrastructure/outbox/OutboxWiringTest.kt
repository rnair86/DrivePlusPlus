package org.rnair.driveplusplus.userservice.infrastructure.outbox

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxCleanup
import com.rnair.drivingplusplus.outbox.OutboxEligibility
import com.rnair.drivingplusplus.outbox.OutboxEventPublisher
import com.rnair.drivingplusplus.outbox.OutboxRelay
import com.rnair.drivingplusplus.outbox.OutboxRelayScheduler
import com.rnair.drivingplusplus.outbox.OutboxRepository
import com.rnair.drivingplusplus.outbox.SendEveryEvent
import io.quarkus.arc.Arc
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier

/** The shared module's beans resolve in the consuming service and stay extensible after extraction. */
@QuarkusTest
class OutboxWiringTest {
    @Inject lateinit var publisher: DomainEventPublisher

    @Test
    fun theOutboxPublisherIsTheOnlyDomainEventPublisher() {
        val publishers = Arc.container().select(DomainEventPublisher::class.java)

        assertTrue(publishers.isResolvable && !publishers.isAmbiguous)
        assertTrue(publisher is OutboxEventPublisher)
    }

    @Test
    fun withoutAServiceCheckEveryEventIsSent() {
        assertTrue(Arc.container().instance(OutboxEligibility::class.java).get() is SendEveryEvent)
    }

    @Test
    fun sharedBeansAndTheirMethodsAreOpenSoTestsAndProxiesCanOverrideThem() {
        listOf(
            OutboxRepository::class.java,
            OutboxRelay::class.java,
            OutboxEventPublisher::class.java,
            OutboxCleanup::class.java,
            OutboxRelayScheduler::class.java,
        ).forEach { type ->
            assertFalse(Modifier.isFinal(type.modifiers), "${type.simpleName} is open")
            val finalMethods =
                type.declaredMethods.filter {
                    Modifier.isFinal(it.modifiers) && !Modifier.isPrivate(it.modifiers) &&
                        !Modifier.isStatic(it.modifiers)
                }
            assertEquals(emptyList<String>(), finalMethods.map { it.name }, "${type.simpleName} has no final public methods")
        }
    }
}
