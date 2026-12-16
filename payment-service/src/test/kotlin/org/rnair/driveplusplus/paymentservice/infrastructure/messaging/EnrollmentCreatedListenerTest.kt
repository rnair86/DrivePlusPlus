package org.rnair.driveplusplus.paymentservice.infrastructure.messaging

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollment
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollmentUseCase
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class EnrollmentCreatedListenerTest {
    @Test
    fun forwardsEnrollmentPayloadToInvoiceGeneration() {
        val generate = mockk<GenerateInvoiceOnEnrollment>()
        val payload =
            EnrollmentCreatedPayload(
                enrollmentId = UUID.randomUUID(),
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("250.00"),
            )
        val envelope =
            EnrollmentCreatedEnvelope(
                eventId = UUID.randomUUID(),
                eventType = "course.enrollment.created",
                occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
                version = "1.0",
                source = "course-service",
                payload = payload,
            )
        every { generate.execute(payload) } just runs

        EnrollmentCreatedListener(generate).onMessage(envelope)

        verify(exactly = 1) { generate.execute(payload) }
    }

    @Test
    fun forwardsAReplayedEnrollmentInsteadOfDroppingIt() {
        val generate = mockk<GenerateInvoiceOnEnrollment>()
        val payload =
            EnrollmentCreatedPayload(
                enrollmentId = UUID.randomUUID(),
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("250.00"),
            )
        val envelope =
            EnrollmentCreatedEnvelope(
                eventId = UUID.randomUUID(),
                eventType = "course.enrollment.created",
                occurredAt = Instant.parse("2026-10-22T12:00:00Z"),
                version = "1.0",
                source = "course-service",
                payload = payload,
            )
        every { generate.execute(payload) } just runs

        val listener = EnrollmentCreatedListener(generate)
        listener.onMessage(envelope)
        listener.onMessage(envelope)

        verify(exactly = 2) { generate.execute(payload) }
    }

    @Test
    fun readsTheCoursePriceFromTheMessageBytes() {
        val generate = mockk<GenerateInvoiceOnEnrollment>()
        val captured = slot<EnrollmentCreatedPayload>()
        every { generate.execute(capture(captured)) } just runs
        EnrollmentCreatedListener(generate).onMessage(enrollmentBody("10.10").toByteArray())
        assertEquals(0, BigDecimal("10.10").compareTo(captured.captured.coursePrice))

        val invoices = mockk<InvoiceRepository>(relaxed = true)
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        assertThrows<InvalidMonetaryAmountException> {
            EnrollmentCreatedListener(GenerateInvoiceOnEnrollmentUseCase(invoices, publisher))
                .onMessage(enrollmentBody("10.0000000000000001").toByteArray())
        }
        verify(exactly = 0) { invoices.insertIfAbsent(any()) }

        val freeInvoices = mockk<InvoiceRepository>(relaxed = true)
        val freePublisher = mockk<DomainEventPublisher>(relaxed = true)
        val free = GenerateInvoiceOnEnrollmentUseCase(freeInvoices, freePublisher)
        EnrollmentCreatedListener(free).onMessage(enrollmentBody("0").toByteArray())
        EnrollmentCreatedListener(free).onMessage(enrollmentBody("0.000").toByteArray())
        EnrollmentCreatedListener(free).onMessage(enrollmentBody("\"0E+8\"").toByteArray())
        verify(exactly = 0) { freeInvoices.insertIfAbsent(any()) }
        verify(exactly = 0) { freePublisher.publish(any()) }

        val tinyInvoices = mockk<InvoiceRepository>(relaxed = true)
        assertThrows<InvalidMonetaryAmountException> {
            EnrollmentCreatedListener(GenerateInvoiceOnEnrollmentUseCase(tinyInvoices, mockk(relaxed = true)))
                .onMessage(enrollmentBody("1e-325").toByteArray())
        }
        verify(exactly = 0) { tinyInvoices.insertIfAbsent(any()) }
    }

    @Test
    fun aReplayedEnrollmentThatInsertsNothingPublishesNothing() {
        val invoices = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        every { invoices.insertIfAbsent(any()) } returns false

        EnrollmentCreatedListener(GenerateInvoiceOnEnrollmentUseCase(invoices, publisher))
            .onMessage(enrollmentBody("10.10").toByteArray())

        verify(exactly = 0) { publisher.publish(any()) }
    }

    private fun enrollmentBody(coursePrice: String): String {
        val id = UUID.randomUUID()
        return """
            {
              "eventId": "$id",
              "eventType": "course.enrollment.created",
              "occurredAt": "2026-10-22T12:00:00Z",
              "version": "1.0",
              "source": "course-service",
              "payload": {
                "enrollmentId": "$id",
                "studentId": "$id",
                "batchId": "$id",
                "courseId": "$id",
                "coursePrice": $coursePrice
              }
            }
            """.trimIndent()
    }
}
