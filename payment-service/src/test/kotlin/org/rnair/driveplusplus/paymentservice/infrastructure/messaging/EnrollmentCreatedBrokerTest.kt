package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import io.smallrye.reactive.messaging.rabbitmq.OutgoingRabbitMQMetadata
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.eclipse.microprofile.reactive.messaging.Channel
import org.eclipse.microprofile.reactive.messaging.Emitter
import org.eclipse.microprofile.reactive.messaging.Message
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class EnrollmentCreatedBrokerTest {
    @Inject
    @Channel("dpp-events-out")
    lateinit var outbound: Emitter<EventEnvelope<*>>

    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun runsInADisposableSchema() = assertEquals(listOf(true), query("SELECT current_schema() LIKE 'dpp_test_%'").map { it.toBoolean() })

    @Test
    fun anEnrollmentEventCreatesTheInvoice() {
        val studentId = UUID.randomUUID()
        val enrollmentId = UUID.randomUUID()

        val envelope =
            EventEnvelope(
                eventType = "course.enrollment.created",
                source = "course-service",
                payload =
                    mapOf(
                        "enrollmentId" to enrollmentId,
                        "studentId" to studentId,
                        "batchId" to UUID.randomUUID(),
                        "courseId" to UUID.randomUUID(),
                        // The largest NUMERIC(10,2): decimals pass through JsonObject as doubles and must stay exact.
                        "coursePrice" to "99999999.99".toBigDecimal(),
                    ),
            )
        outbound.send(
            Message.of(envelope).addMetadata(
                OutgoingRabbitMQMetadata.builder().withRoutingKey(envelope.eventType).build(),
            ),
        )

        awaitRows(
            listOf("$studentId:99999999.99"),
            "SELECT student_id || ':' || amount FROM invoices WHERE enrollment_id = ?1",
            enrollmentId,
        )
    }

    @Test
    fun anExactCentPriceIsStoredAndAFractionalCentPriceIsNot() {
        val studentId = UUID.randomUUID()
        val fractionalEnrollment = UUID.randomUUID()
        val exactEnrollment = UUID.randomUUID()

        val deadBefore = DisposableInfrastructureResource.deadLettered()
        send(studentId, fractionalEnrollment, "10.0000000000000001".toBigDecimal())
        send(studentId, exactEnrollment, "10.10".toBigDecimal())

        awaitRows(
            listOf("$studentId:10.10"),
            "SELECT student_id || ':' || amount FROM invoices WHERE enrollment_id = ?1",
            exactEnrollment,
        )
        awaitDeadLetters(deadBefore + 1)
        assertEquals(
            emptyList<String>(),
            query("SELECT amount::text FROM invoices WHERE enrollment_id = ?1", fractionalEnrollment),
        )
    }

    private fun send(
        studentId: UUID,
        enrollmentId: UUID,
        price: BigDecimal,
    ) {
        val envelope =
            EventEnvelope(
                eventType = "course.enrollment.created",
                source = "course-service",
                payload =
                    mapOf(
                        "enrollmentId" to enrollmentId,
                        "studentId" to studentId,
                        "batchId" to UUID.randomUUID(),
                        "courseId" to UUID.randomUUID(),
                        "coursePrice" to price,
                    ),
            )
        outbound.send(
            Message.of(envelope).addMetadata(
                OutgoingRabbitMQMetadata.builder().withRoutingKey(envelope.eventType).build(),
            ),
        )
    }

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

    private fun awaitDeadLetters(expected: Long) {
        val deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos()
        var actual = DisposableInfrastructureResource.deadLettered()
        while (actual < expected && System.nanoTime() < deadline) {
            Thread.sleep(200)
            actual = DisposableInfrastructureResource.deadLettered()
        }
        assertEquals(expected, actual)
    }
}
