package org.rnair.driveplusplus.paymentservice.application.usecase

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import com.rnair.drivingplusplus.commons.event.EventEnvelope
import org.rnair.driveplusplus.paymentservice.core.exceptions.DuplicateEnrollmentInvoiceException
import org.rnair.driveplusplus.paymentservice.core.exceptions.IdempotencyConflictException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceAlreadyPaidException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceCancelledException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceHasPaymentsException
import org.rnair.driveplusplus.paymentservice.core.exceptions.InvoiceNotFoundException
import org.rnair.driveplusplus.paymentservice.core.exceptions.OverpaymentException
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceBalance
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceStatus
import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.models.PaymentId
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository
import org.rnair.driveplusplus.paymentservice.core.repository.PaymentRepository
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class InvoiceCreatedPayload(
    val invoiceId: UUID,
    val studentId: UUID,
    val amount: BigDecimal,
    val dueDate: LocalDate,
)

data class EnrollmentCreatedPayload(
    val enrollmentId: UUID,
    val studentId: UUID,
    val batchId: UUID,
    val courseId: UUID,
    val coursePrice: BigDecimal,
)

data class PaymentReceivedPayload(
    val invoiceId: UUID,
    val studentId: UUID,
    val amount: BigDecimal,
    val paidAt: Instant,
)

data class PaymentReminderDuePayload(
    val invoiceId: UUID,
    val studentId: UUID,
    val amount: BigDecimal,
    val dueDate: LocalDate,
)

interface CreateInvoice {
    fun execute(
        studentId: UUID,
        enrollmentId: UUID?,
        amount: BigDecimal,
        dueDate: LocalDate,
    ): Invoice
}

interface GenerateInvoiceOnEnrollment {
    fun execute(payload: EnrollmentCreatedPayload)
}

interface RecordPayment {
    fun execute(
        invoiceId: InvoiceId,
        amount: BigDecimal,
        method: String,
        idempotencyKey: UUID? = null,
    ): Payment
}

interface CancelInvoice {
    fun execute(id: InvoiceId)
}

interface FindDueReminderInvoices {
    fun execute()
}

interface MarkOverdueInvoices {
    fun execute()
}

class CreateInvoiceUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val eventPublisher: DomainEventPublisher,
) : CreateInvoice {
    override fun execute(
        studentId: UUID,
        enrollmentId: UUID?,
        amount: BigDecimal,
        dueDate: LocalDate,
    ): Invoice {
        val cents = MonetaryAmount.requirePositiveCents(amount)
        val invoice = Invoice(InvoiceId(UUID.randomUUID()), studentId, enrollmentId, cents, dueDate)
        if (enrollmentId == null) {
            invoiceRepository.save(invoice)
        } else if (!invoiceRepository.insertIfAbsent(invoice)) {
            throw DuplicateEnrollmentInvoiceException(enrollmentId)
        }
        eventPublisher.publish(
            EventEnvelope(
                eventType = "payment.invoice.created",
                source = "payment-service",
                payload = InvoiceCreatedPayload(invoice.id.value, studentId, cents, dueDate),
            ),
        )
        return invoice
    }
}

class GenerateInvoiceOnEnrollmentUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val eventPublisher: DomainEventPublisher,
) : GenerateInvoiceOnEnrollment {
    override fun execute(payload: EnrollmentCreatedPayload) {
        val cents = MonetaryAmount.enrollmentPrice(payload.coursePrice) ?: return
        val dueDate = LocalDate.now().plusDays(14)
        val invoice =
            Invoice(
                InvoiceId(UUID.randomUUID()),
                payload.studentId,
                payload.enrollmentId,
                cents,
                dueDate,
            )
        if (!invoiceRepository.insertIfAbsent(invoice)) return
        eventPublisher.publish(
            EventEnvelope(
                eventType = "payment.invoice.created",
                source = "payment-service",
                payload = InvoiceCreatedPayload(invoice.id.value, payload.studentId, cents, dueDate),
            ),
        )
    }
}

class RecordPaymentUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val paymentRepository: PaymentRepository,
    private val eventPublisher: DomainEventPublisher,
) : RecordPayment {
    override fun execute(
        invoiceId: InvoiceId,
        amount: BigDecimal,
        method: String,
        idempotencyKey: UUID?,
    ): Payment {
        val cents = MonetaryAmount.requirePositiveCents(amount)
        val invoice = invoiceRepository.findByIdForUpdate(invoiceId) ?: throw InvoiceNotFoundException(invoiceId)
        // Looked up under the invoice lock and before the status checks: a replay of the settling payment must succeed.
        val replayed = idempotencyKey?.let(paymentRepository::findByIdempotencyKey)
        if (replayed != null) {
            val sameRequest = replayed.invoiceId == invoiceId && replayed.amount.compareTo(cents) == 0 && replayed.method == method
            if (!sameRequest) throw IdempotencyConflictException(idempotencyKey)
            return replayed
        }
        if (invoice.status == InvoiceStatus.CANCELLED) throw InvoiceCancelledException(invoiceId)
        if (invoice.status == InvoiceStatus.PAID) throw InvoiceAlreadyPaidException(invoiceId)

        val alreadyPaid = paymentRepository.sumPaidForInvoice(invoiceId)
        val newTotal = alreadyPaid.add(cents)
        if (newTotal.compareTo(invoice.amount) > 0) throw OverpaymentException(invoiceId)

        // The column keeps microseconds; truncating makes a replay return the same paidAt.
        val paidAt = Instant.now().truncatedTo(ChronoUnit.MICROS)
        val payment = Payment(PaymentId(UUID.randomUUID()), invoiceId, cents, paidAt, method, idempotencyKey)
        if (idempotencyKey == null) {
            paymentRepository.save(payment)
        } else if (!paymentRepository.insertIfAbsent(payment)) {
            // Only a request for another invoice can get here; this invoice's lock serialises its own retries.
            throw IdempotencyConflictException(idempotencyKey)
        }
        if (newTotal.compareTo(invoice.amount) == 0) invoiceRepository.updateStatus(invoiceId, InvoiceStatus.PAID)

        eventPublisher.publish(
            EventEnvelope(
                eventType = "payment.received",
                source = "payment-service",
                payload = PaymentReceivedPayload(invoiceId.value, invoice.studentId, cents, payment.paidAt),
            ),
        )
        return payment
    }
}

class CancelInvoiceUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val paymentRepository: PaymentRepository,
) : CancelInvoice {
    override fun execute(id: InvoiceId) {
        val invoice = invoiceRepository.findByIdForUpdate(id) ?: throw InvoiceNotFoundException(id)
        if (invoice.status == InvoiceStatus.PAID) throw InvoiceAlreadyPaidException(id)
        if (invoice.status == InvoiceStatus.CANCELLED) throw InvoiceCancelledException(id)
        if (paymentRepository.existsForInvoice(id)) throw InvoiceHasPaymentsException(id)
        invoiceRepository.updateStatus(id, InvoiceStatus.CANCELLED)
    }
}

class ListInvoicesForStudentUseCase(
    private val repo: InvoiceRepository,
    private val payments: PaymentRepository,
) {
    fun execute(studentId: UUID): List<InvoiceBalance> {
        val invoices = repo.listByStudent(studentId)
        val paid = payments.sumPaidByInvoiceIds(invoices.map { it.id })
        return invoices.map { invoice -> paid[invoice.id]?.let { InvoiceBalance(invoice, it) } ?: InvoiceBalance(invoice) }
    }
}

class FindDueReminderInvoicesUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val eventPublisher: DomainEventPublisher,
) : FindDueReminderInvoices {
    override fun execute() {
        invoiceRepository.claimDueReminders(withinDays = 3).forEach { invoice ->
            eventPublisher.publish(
                EventEnvelope(
                    eventType = "payment.reminder.due",
                    source = "payment-service",
                    payload = PaymentReminderDuePayload(invoice.id.value, invoice.studentId, invoice.amount, invoice.dueDate),
                ),
            )
        }
    }
}

class MarkOverdueInvoicesUseCase(
    private val invoiceRepository: InvoiceRepository,
    private val eventPublisher: DomainEventPublisher,
) : MarkOverdueInvoices {
    override fun execute() {
        invoiceRepository.claimOverdue(LocalDate.now()).forEach { invoice ->
            eventPublisher.publish(
                EventEnvelope(
                    eventType = "payment.overdue",
                    source = "payment-service",
                    payload =
                        mapOf(
                            "invoiceId" to invoice.id.value,
                            "studentId" to invoice.studentId,
                            "amount" to invoice.amount,
                            "dueDate" to invoice.dueDate,
                        ),
                ),
            )
        }
    }
}
