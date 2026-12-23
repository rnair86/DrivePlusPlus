package org.rnair.driveplusplus.paymentservice.infrastructure.adapter

import com.rnair.drivingplusplus.commons.event.DomainEventPublisher
import jakarta.enterprise.context.ApplicationScoped
import jakarta.transaction.Transactional
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.CancelInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoice
import org.rnair.driveplusplus.paymentservice.application.usecase.CreateInvoiceUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.EnrollmentCreatedPayload
import org.rnair.driveplusplus.paymentservice.application.usecase.FindDueReminderInvoices
import org.rnair.driveplusplus.paymentservice.application.usecase.FindDueReminderInvoicesUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollment
import org.rnair.driveplusplus.paymentservice.application.usecase.GenerateInvoiceOnEnrollmentUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.MarkOverdueInvoices
import org.rnair.driveplusplus.paymentservice.application.usecase.MarkOverdueInvoicesUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPayment
import org.rnair.driveplusplus.paymentservice.application.usecase.RecordPaymentUseCase
import org.rnair.driveplusplus.paymentservice.core.models.Invoice
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository
import org.rnair.driveplusplus.paymentservice.core.repository.PaymentRepository
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@ApplicationScoped
class CreateInvoiceAdapter(
    invoiceRepository: InvoiceRepository,
    eventPublisher: DomainEventPublisher,
) : CreateInvoice {
    private val delegate = CreateInvoiceUseCase(invoiceRepository, eventPublisher)

    @Transactional
    override fun execute(
        studentId: UUID,
        enrollmentId: UUID?,
        amount: BigDecimal,
        dueDate: LocalDate,
    ): Invoice = delegate.execute(studentId, enrollmentId, amount, dueDate)
}

@ApplicationScoped
class GenerateInvoiceOnEnrollmentAdapter(
    invoiceRepository: InvoiceRepository,
    eventPublisher: DomainEventPublisher,
) : GenerateInvoiceOnEnrollment {
    private val delegate = GenerateInvoiceOnEnrollmentUseCase(invoiceRepository, eventPublisher)

    @Transactional
    override fun execute(payload: EnrollmentCreatedPayload) = delegate.execute(payload)
}

@ApplicationScoped
class RecordPaymentAdapter(
    invoiceRepository: InvoiceRepository,
    paymentRepository: PaymentRepository,
    eventPublisher: DomainEventPublisher,
) : RecordPayment {
    private val delegate = RecordPaymentUseCase(invoiceRepository, paymentRepository, eventPublisher)

    @Transactional
    override fun execute(
        invoiceId: InvoiceId,
        amount: BigDecimal,
        method: String,
        idempotencyKey: UUID?,
    ): Payment = delegate.execute(invoiceId, amount, method, idempotencyKey)
}

@ApplicationScoped
class CancelInvoiceAdapter(
    invoiceRepository: InvoiceRepository,
    paymentRepository: PaymentRepository,
) : CancelInvoice {
    private val delegate = CancelInvoiceUseCase(invoiceRepository, paymentRepository)

    @Transactional
    override fun execute(id: InvoiceId) = delegate.execute(id)
}

@ApplicationScoped
class FindDueReminderInvoicesAdapter(
    invoiceRepository: InvoiceRepository,
    eventPublisher: DomainEventPublisher,
) : FindDueReminderInvoices {
    private val delegate = FindDueReminderInvoicesUseCase(invoiceRepository, eventPublisher)

    @Transactional
    override fun execute() = delegate.execute()
}

@ApplicationScoped
class MarkOverdueInvoicesAdapter(
    invoiceRepository: InvoiceRepository,
    eventPublisher: DomainEventPublisher,
) : MarkOverdueInvoices {
    private val delegate = MarkOverdueInvoicesUseCase(invoiceRepository, eventPublisher)

    @Transactional
    override fun execute() = delegate.execute()
}
