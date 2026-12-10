package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import io.quarkus.narayana.jta.QuarkusTransaction
import io.quarkus.test.common.QuarkusTestResource
import io.quarkus.test.junit.QuarkusTest
import jakarta.inject.Inject
import jakarta.persistence.EntityManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.util.UUID

@QuarkusTest
@QuarkusTestResource(value = DisposableInfrastructureResource::class, restrictToAnnotatedClass = true)
class EnrollmentCreatedBrokerTest {
    @Inject
    lateinit var entityManager: EntityManager

    @Test
    fun runsInADisposableSchema() = assertEquals(listOf(true), query("SELECT current_schema() LIKE 'dpp_test_%'").map { it.toBoolean() })

    @Test
    fun anEnrollmentEventCreatesTheInvoice() {
        val studentId = UUID.randomUUID()
        val enrollmentId = UUID.randomUUID()

        // The price is written as digits. A converter that parses it as a double would change 99999999.99.
        send(studentId, enrollmentId, "99999999.99".toBigDecimal())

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
        val body =
            """
            {"eventId":"${UUID.randomUUID()}","eventType":"course.enrollment.created","occurredAt":"2026-10-22T12:00:00Z",
             "version":"1.0","source":"course-service","payload":{"enrollmentId":"$enrollmentId","studentId":"$studentId",
             "batchId":"${UUID.randomUUID()}","courseId":"${UUID.randomUUID()}","coursePrice":${price.toPlainString()}}}
            """.trimIndent().toByteArray()
        DisposableInfrastructureResource.publish("course.enrollment.created", body)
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
