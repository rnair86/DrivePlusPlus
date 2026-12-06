package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class UserRegisteredBrokerTest {
    @Inject
    lateinit var publisher: DomainEventPublisher

    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun runsInADisposableSchema() = assertEquals(listOf(true), query("SELECT current_schema() LIKE 'dpp_test_%'").map { it.toBoolean() })

    @Test
    fun aStudentRegistrationFromTheOutboxRelaySeedsTheStudentDefaults() {
        val studentId = UUID.randomUUID()

        DisposableInfrastructureResource.publishAsOutboxRelay(registration("user.student.registered", "studentId", studentId))

        awaitRows(listOf("7"), "SELECT count(*) FROM notification_preferences WHERE user_id = ?1", studentId)
    }

    @Test
    fun anInstructorRegistrationFromTheEmitterSeedsTheInstructorDefaults() {
        val instructorId = UUID.randomUUID()

        publisher.publish(registration("user.instructor.registered", "instructorId", instructorId))

        awaitRows(listOf("2"), "SELECT count(*) FROM notification_preferences WHERE user_id = ?1", instructorId)
    }

    private fun registration(
        eventType: String,
        idField: String,
        userId: UUID,
    ) = EventEnvelope(
        eventType = eventType,
        source = "user-service",
        payload = mapOf(idField to userId, "email" to "someone@example.test", "firstName" to "A", "lastName" to "B"),
    )

    private fun query(
        sql: String,
        vararg parameters: Any,
    ): List<String> =
        QuarkusTransaction.requiringNew().call {
            val query = entityManager.createNativeQuery(sql)
            parameters.forEachIndexed { index, value -> query.setParameter(index + 1, value) }
            query.resultList.map { it.toString() }
        }

    private fun awaitRows(
        expected: List<String>,
        sql: String,
        vararg parameters: Any,
    ) {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        var actual = query(sql, *parameters)
        while (actual != expected && System.nanoTime() < deadline) {
            Thread.sleep(200)
            actual = query(sql, *parameters)
        }
        assertEquals(expected, actual, "dead-lettered messages: ${DisposableInfrastructureResource.deadLettered()}")
    }
}
