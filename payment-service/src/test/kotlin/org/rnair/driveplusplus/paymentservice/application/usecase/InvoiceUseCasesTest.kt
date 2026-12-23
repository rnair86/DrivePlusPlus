package org.rnair.driveplusplus.paymentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeout
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.rnair.driveplusplus.paymentservice.core.exceptions.DuplicateEnrollmentInvoiceException
import org.rnair.driveplusplus.paymentservice.core.exceptions.IdempotencyConflictException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvalidMonetaryAmountException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceAlreadyPaidException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceCancelledException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceHasPaymentsException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceNotFoundException
import org.rnair.driveplusplus.paymentservice.core.exceptions.OverpaymentException
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository
import org.rnair.driveplusplus.paymentservice.core.repository.PaymentRepository
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

class InvoiceUseCasesTest {
    @Test
    fun createsInvoiceAndPublishesCreatedEvent() {
        val studentId = UUID.fromString("00000000-0000-0000-0000-00000000b001")
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-00000000b002")
        val dueDate = LocalDate.of(2026, 11, 5)
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.insertIfAbsent(any()) } returns true
        every { publisher.publish(capture(envelope)) } just runs

        val saved = CreateInvoiceUseCase(repo, publisher).execute(studentId, enrollmentId, BigDecimal("150.00"), dueDate)

        assertEquals(studentId, saved.studentId)
        assertEquals(enrollmentId, saved.enrollmentId)
        assertEquals(InvoiceStatus.PENDING, saved.status)
        assertEquals("payment.invoice.created", envelope.captured.eventType)
        val payload = envelope.captured.payload as InvoiceCreatedPayload
        assertEquals(saved.id.value, payload.invoiceId)
        assertEquals(0, BigDecimal("150.00").compareTo(payload.amount))
        assertEquals(dueDate, payload.dueDate)
    }

    @Test
    fun rejectsASecondManualInvoiceForTheSameEnrollmentBeforePublishing() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val enrollmentId = UUID.fromString("00000000-0000-0000-0000-00000000b002")
        every { repo.insertIfAbsent(any()) } returns false

        assertThrows<DuplicateEnrollmentInvoiceException> {
            CreateInvoiceUseCase(repo, publisher).execute(
                UUID.randomUUID(),
                enrollmentId,
                BigDecimal("150.00"),
                LocalDate.of(2026, 11, 5),
            )
        }

        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsNonpositiveFractionalAndOutOfRangeInvoiceAmountsWithoutSaving() {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        val useCase = CreateInvoiceUseCase(repo, publisher)

        listOf("0.00", "-1.00", "10.001", "100000000.00").forEach { raw ->
            assertThrows<InvalidMonetaryAmountException> {
                useCase.execute(UUID.randomUUID(), null, BigDecimal(raw), LocalDate.of(2026, 12, 20))
            }
        }

        verify(exactly = 0) { repo.save(any()) }
        verify(exactly = 0) { repo.insertIfAbsent(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsAnExtremeExponentBeforeRescaling() {
        assertTimeout(Duration.ofSeconds(2)) {
            val huge = assertThrows<InvalidMonetaryAmountException> { MonetaryAmount.requirePositiveCents(BigDecimal("1e50000000")) }
            val tiny = assertThrows<InvalidMonetaryAmountException> { MonetaryAmount.requirePositiveCents(BigDecimal("1e-50000000")) }
            val zero = assertThrows<InvalidMonetaryAmountException> { MonetaryAmount.requirePositiveCents(BigDecimal("0e50000000")) }

            assertEquals("Amount is outside the supported range", huge.message)
            assertEquals("Amount must be exact to the cent", tiny.message)
            assertEquals("Amount must be positive", zero.message)
            assertEquals(null, MonetaryAmount.enrollmentPrice(BigDecimal("0e-50000000")))
            assertEquals(null, MonetaryAmount.enrollmentPrice(BigDecimal("0E+8")))
            assertEquals(
                "Amount must be positive",
                assertThrows<InvalidMonetaryAmountException> { MonetaryAmount.requirePositiveCents(BigDecimal("0E+8")) }.message,
            )
        }
    }

    @Test
    fun storesAnInvoiceAmountThatIsExactToTheCentWithTrailingZeros() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val stored = slot<Invoice>()
        every { repo.save(capture(stored)) } answers { firstArg() }
        every { publisher.publish(any()) } just runs

        val saved =
            CreateInvoiceUseCase(repo, publisher).execute(
                UUID.randomUUID(),
                null,
                BigDecimal("150.100"),
                LocalDate.of(2026, 12, 20),
            )

        assertEquals(2, saved.amount.scale())
        assertEquals(0, BigDecimal("150.10").compareTo(saved.amount))
        assertEquals(0, BigDecimal("150.10").compareTo(stored.captured.amount))
    }

    @Test
    fun repeatedZeroPriceEnrollmentCreatesNoInvoiceOrEvent() {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        val useCase = GenerateInvoiceOnEnrollmentUseCase(repo, publisher)
        val payload =
            EnrollmentCreatedPayload(
                enrollmentId = UUID.randomUUID(),
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("0.00"),
            )

        useCase.execute(payload)
        useCase.execute(payload.copy(coursePrice = BigDecimal("0.000")))

        verify(exactly = 0) { repo.insertIfAbsent(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun invalidCoursePriceIsNotTreatedAsFree() {
        val repo = mockk<InvoiceRepository>(relaxed = true)
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        val useCase = GenerateInvoiceOnEnrollmentUseCase(repo, publisher)

        listOf("-1.00", "0.001", "100000000.00").forEach { raw ->
            assertThrows<InvalidMonetaryAmountException> {
                useCase.execute(
                    EnrollmentCreatedPayload(
                        enrollmentId = UUID.randomUUID(),
                        studentId = UUID.randomUUID(),
                        batchId = UUID.randomUUID(),
                        courseId = UUID.randomUUID(),
                        coursePrice = BigDecimal(raw),
                    ),
                )
            }
        }

        verify(exactly = 0) { repo.insertIfAbsent(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun acceptsTheLargestPositiveAmountTheDatabaseCanStore() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.insertIfAbsent(any()) } returns true
        every { publisher.publish(any()) } just runs

        val saved =
            CreateInvoiceUseCase(repo, publisher).execute(
                UUID.randomUUID(),
                UUID.randomUUID(),
                BigDecimal("99999999.990"),
                LocalDate.of(2026, 12, 20),
            )

        assertEquals(0, BigDecimal("99999999.99").compareTo(saved.amount))
        assertEquals(2, saved.amount.scale())
    }

    @Test
    fun createsAnotherStandaloneInvoiceWhenThereIsNoEnrollment() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs

        val saved =
            CreateInvoiceUseCase(repo, publisher).execute(
                UUID.randomUUID(),
                null,
                BigDecimal("40.00"),
                LocalDate.of(2026, 11, 5),
            )

        assertEquals(null, saved.enrollmentId)
        verify(exactly = 1) { repo.save(any()) }
        verify(exactly = 0) { repo.insertIfAbsent(any()) }
    }

    @Test
    fun generatesInvoiceDueFourteenDaysAfterEnrollment() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val envelope = slot<EventEnvelope<*>>()
        val payload =
            EnrollmentCreatedPayload(
                enrollmentId = UUID.randomUUID(),
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("499.50"),
            )
        val inserted = slot<Invoice>()
        every { repo.insertIfAbsent(capture(inserted)) } returns true
        every { publisher.publish(capture(envelope)) } just runs

        GenerateInvoiceOnEnrollmentUseCase(repo, publisher).execute(payload)

        assertEquals(payload.enrollmentId, inserted.captured.enrollmentId)
        assertEquals(LocalDate.now().plusDays(14), inserted.captured.dueDate)
        assertEquals(0, BigDecimal("499.50").compareTo(inserted.captured.amount))
        assertEquals("payment.invoice.created", envelope.captured.eventType)
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun replayedEnrollmentDoesNotPublishAnotherInvoiceCreatedEvent() {
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val payload =
            EnrollmentCreatedPayload(
                enrollmentId = UUID.randomUUID(),
                studentId = UUID.randomUUID(),
                batchId = UUID.randomUUID(),
                courseId = UUID.randomUUID(),
                coursePrice = BigDecimal("499.50"),
            )
        every { repo.insertIfAbsent(any()) } returns false

        GenerateInvoiceOnEnrollmentUseCase(repo, publisher).execute(payload)

        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun recordsPartialPaymentWithoutMarkingTheInvoicePaid() {
        val existing = invoice(amount = BigDecimal("100.00"))
        val envelope = slot<EventEnvelope<*>>()
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing
        every { payments.sumPaidForInvoice(existing.id) } returns BigDecimal("40.00")
        every { payments.save(any()) } answers { firstArg() }
        every { publisher.publish(capture(envelope)) } just runs

        val payment = RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal("10.0"), "CARD")

        assertEquals("CARD", payment.method)
        assertEquals(0, BigDecimal("10.0").compareTo(payment.amount))
        assertEquals("payment.received", envelope.captured.eventType)
        val payload = envelope.captured.payload as PaymentReceivedPayload
        assertEquals(existing.studentId, payload.studentId)
        verify(exactly = 0) { invoices.updateStatus(any(), any()) }
    }

    @Test
    fun marksInvoicePaidWhenThePaymentCompletesTheBalance() {
        val existing = invoice(amount = BigDecimal("100.00"), status = InvoiceStatus.OVERDUE)
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing
        every { payments.sumPaidForInvoice(existing.id) } returns BigDecimal("40.00")
        every { payments.save(any()) } answers { firstArg() }
        every { invoices.updateStatus(existing.id, InvoiceStatus.PAID) } just runs
        every { publisher.publish(any()) } just runs

        RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal("60.00"), "CASH")

        verify(exactly = 1) { invoices.updateStatus(existing.id, InvoiceStatus.PAID) }
        verify(exactly = 1) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenPaymentExceedsTheBalanceAndPublishesNothing() {
        val existing = invoice(amount = BigDecimal("100.00"))
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing
        every { payments.sumPaidForInvoice(existing.id) } returns BigDecimal("90.00")

        assertThrows<OverpaymentException> {
            RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal("20.00"), "CASH")
        }
        verify(exactly = 0) { payments.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun rejectsInvalidPaymentAmountsBeforeLockingOrSaving() {
        val invoices = mockk<InvoiceRepository>(relaxed = true)
        val payments = mockk<PaymentRepository>(relaxed = true)
        val publisher = mockk<DomainEventPublisher>(relaxed = true)
        val useCase = RecordPaymentUseCase(invoices, payments, publisher)

        listOf("0", "-5.00", "1.001", "100000000.00").forEach { raw ->
            assertThrows<InvalidMonetaryAmountException> {
                useCase.execute(InvoiceId(UUID.randomUUID()), BigDecimal(raw), "CASH")
            }
        }

        verify(exactly = 0) { invoices.findByIdForUpdate(any()) }
        verify(exactly = 0) { payments.save(any()) }
        verify(exactly = 0) { invoices.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun normalizesAPaymentThatIsExactToTheCent() {
        val existing = invoice(amount = BigDecimal("100.00"))
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing
        every { payments.sumPaidForInvoice(existing.id) } returns BigDecimal("40.00")
        every { payments.save(any()) } answers { firstArg() }
        every { publisher.publish(any()) } just runs

        val payment = RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal("10.100"), "CARD")

        assertEquals(2, payment.amount.scale())
        assertEquals(0, BigDecimal("10.10").compareTo(payment.amount))
        verify(exactly = 0) { invoices.updateStatus(any(), any()) }
    }

    @Test
    fun throwsWhenPayingAPaidInvoice() {
        val existing = invoice(status = InvoiceStatus.PAID)
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing

        assertThrows<InvoiceAlreadyPaidException> {
            RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal.TEN, "CASH")
        }
        verify(exactly = 0) { payments.save(any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun throwsWhenPayingACancelledInvoice() {
        val existing = invoice(status = InvoiceStatus.CANCELLED)
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { invoices.findByIdForUpdate(existing.id) } returns existing

        assertThrows<InvoiceCancelledException> {
            RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal.TEN, "CASH")
        }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun cancelsUnpaidPendingAndOverdueInvoicesUnderTheInvoiceLock() {
        listOf(InvoiceStatus.PENDING, InvoiceStatus.OVERDUE).forEach { status ->
            val existing = invoice(status = status)
            val repo = mockk<InvoiceRepository>()
            val payments = mockk<PaymentRepository>()
            every { repo.findByIdForUpdate(existing.id) } returns existing
            every { payments.existsForInvoice(existing.id) } returns false
            every { repo.updateStatus(existing.id, InvoiceStatus.CANCELLED) } just runs

            CancelInvoiceUseCase(repo, payments).execute(existing.id)

            verify(exactly = 1) { repo.updateStatus(existing.id, InvoiceStatus.CANCELLED) }
            verify(exactly = 0) { repo.findByInvoiceId(any()) }
        }
    }

    @Test
    fun rejectsCancellingAPartiallyPaidInvoice() {
        listOf(InvoiceStatus.PENDING, InvoiceStatus.OVERDUE).forEach { status ->
            val existing = invoice(status = status)
            val repo = mockk<InvoiceRepository>()
            val payments = mockk<PaymentRepository>()
            every { repo.findByIdForUpdate(existing.id) } returns existing
            every { payments.existsForInvoice(existing.id) } returns true

            assertThrows<InvoiceHasPaymentsException> { CancelInvoiceUseCase(repo, payments).execute(existing.id) }
            verify(exactly = 0) { repo.updateStatus(any(), any()) }
        }
    }

    @Test
    fun throwsWhenCancellingAPaidInvoice() {
        val existing = invoice(status = InvoiceStatus.PAID)
        val repo = mockk<InvoiceRepository>()
        every { repo.findByIdForUpdate(existing.id) } returns existing

        assertThrows<InvoiceAlreadyPaidException> { CancelInvoiceUseCase(repo, mockk()).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun throwsWhenCancellingAnAlreadyCancelledInvoice() {
        val existing = invoice(status = InvoiceStatus.CANCELLED)
        val repo = mockk<InvoiceRepository>()
        every { repo.findByIdForUpdate(existing.id) } returns existing

        assertThrows<InvoiceCancelledException> { CancelInvoiceUseCase(repo, mockk()).execute(existing.id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun throwsNotFoundWhenCancellingAMissingInvoice() {
        val id = InvoiceId(UUID.randomUUID())
        val repo = mockk<InvoiceRepository>()
        every { repo.findByIdForUpdate(id) } returns null

        assertThrows<InvoiceNotFoundException> { CancelInvoiceUseCase(repo, mockk()).execute(id) }
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun publishesDueReminderAndMarksItSent() {
        val existing = invoice()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.claimDueReminders(3) } returns listOf(existing)
        every { publisher.publish(capture(envelope)) } just runs

        FindDueReminderInvoicesUseCase(repo, publisher).execute()

        assertEquals("payment.reminder.due", envelope.captured.eventType)
        val payload = envelope.captured.payload as PaymentReminderDuePayload
        assertEquals(existing.id.value, payload.invoiceId)
        assertEquals(existing.dueDate, payload.dueDate)
        verify(exactly = 0) { repo.updateStatus(any(), any()) }
    }

    @Test
    fun publishesOverdueEventForEachMarkedInvoice() {
        val existing = invoice()
        val envelope = slot<EventEnvelope<*>>()
        val repo = mockk<InvoiceRepository>()
        val publisher = mockk<DomainEventPublisher>()
        every { repo.claimOverdue(LocalDate.now()) } returns listOf(existing)
        every { publisher.publish(capture(envelope)) } just runs

        MarkOverdueInvoicesUseCase(repo, publisher).execute()

        assertEquals("payment.overdue", envelope.captured.eventType)
        @Suppress("UNCHECKED_CAST")
        val payload = envelope.captured.payload as Map<String, Any>
        assertEquals(existing.id.value, payload["invoiceId"])
        assertEquals(existing.studentId, payload["studentId"])
        assertEquals(existing.dueDate, payload["dueDate"])
    }

    @Test
    fun aKeyTakenByAnotherInvoiceMidRequestIsAConflict() {
        val existing = invoice(amount = BigDecimal("100.00"))
        val invoices = mockk<InvoiceRepository>()
        val payments = mockk<PaymentRepository>()
        val publisher = mockk<DomainEventPublisher>()
        val key = UUID.randomUUID()
        every { invoices.findByIdForUpdate(existing.id) } returns existing
        every { payments.findByIdempotencyKey(key) } returns null
        every { payments.sumPaidForInvoice(existing.id) } returns BigDecimal.ZERO
        every { payments.insertIfAbsent(any()) } returns false

        assertThrows<IdempotencyConflictException> {
            RecordPaymentUseCase(invoices, payments, publisher).execute(existing.id, BigDecimal("100.00"), "CASH", key)
        }

        verify(exactly = 0) { invoices.updateStatus(any(), any()) }
        verify(exactly = 0) { publisher.publish(any()) }
    }

    @Test
    fun useCasesCarryNoFrameworkAnnotations() {
        val useCases =
            listOf(
                CreateInvoiceUseCase::class.java,
                GenerateInvoiceOnEnrollmentUseCase::class.java,
                RecordPaymentUseCase::class.java,
                CancelInvoiceUseCase::class.java,
                ListInvoicesForStudentUseCase::class.java,
                FindDueReminderInvoicesUseCase::class.java,
                MarkOverdueInvoicesUseCase::class.java,
            )
        val annotations =
            useCases.flatMap { useCase ->
                val constructors =
                    useCase.declaredConstructors.flatMap {
                        it.declaredAnnotations.toList() + it.parameterAnnotations.flatten()
                    }
                val methods =
                    useCase.declaredMethods.flatMap {
                        it.declaredAnnotations.toList() + it.parameterAnnotations.flatten()
                    }
                (useCase.declaredAnnotations.toList() + constructors + methods)
                    .map { "${useCase.simpleName} @${it.annotationClass.java.name}" }
            }
        val frameworkAnnotations =
            annotations.filter {
                listOf(" @jakarta.", " @io.quarkus.", " @org.eclipse.microprofile.").any(it::contains)
            }
        assertTrue(frameworkAnnotations.isEmpty(), "framework annotations found: $frameworkAnnotations")
    }

    @Test
    fun coreAndApplicationSourcesImportNoFrameworkPackages() {
        val forbidden = Regex("""^\s*import\s+(jakarta|io\.quarkus|org\.eclipse\.microprofile|io\.smallrye)\.""")
        val offending =
            listOf("core", "application").flatMap { layer ->
                val files =
                    Files.walk(Path.of("src/main/kotlin/org/rnair/driveplusplus/paymentservice", layer)).use { paths ->
                        paths.filter { it.toString().endsWith(".kt") }.toList()
                    }
                assertTrue(files.isNotEmpty(), "no Kotlin sources found in $layer")
                files.flatMap { file ->
                    Files.readAllLines(file).filter(forbidden::containsMatchIn).map { "$file: $it" }
                }
            }
        assertTrue(offending.isEmpty(), "framework imports found: $offending")
    }

    private fun invoice(
        amount: BigDecimal = BigDecimal("100.00"),
        status: InvoiceStatus = InvoiceStatus.PENDING,
    ) = Invoice(
        id = InvoiceId(UUID.fromString("00000000-0000-0000-0000-00000000b010")),
        studentId = UUID.fromString("00000000-0000-0000-0000-00000000b001"),
        enrollmentId = null,
        amount = amount,
        dueDate = LocalDate.of(2026, 11, 5),
        status = status,
    )
}
