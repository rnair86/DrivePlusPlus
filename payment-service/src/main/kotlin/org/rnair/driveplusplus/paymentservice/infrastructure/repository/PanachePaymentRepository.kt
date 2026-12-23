package org.rnair.driveplusplus.paymentservice.infrastructure.repository

import io.quarkus.hibernate.orm.panache.kotlin.PanacheRepositoryBase
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.paymentservice.core.models.InvoiceId
import org.rnair.driveplusplus.paymentservice.core.models.MonetaryAmount
import org.rnair.driveplusplus.paymentservice.core.models.Payment
import org.rnair.driveplusplus.paymentservice.core.repository.PaymentRepository
import org.rnair.driveplusplus.paymentservice.infrastructure.entities.PaymentJpaEntity
import org.rnair.driveplusplus.paymentservice.infrastructure.mappers.PaymentMapper
import java.math.BigDecimal
import java.util.UUID

@ApplicationScoped
class PanachePaymentRepository :
    PaymentRepository,
    PanacheRepositoryBase<PaymentJpaEntity, UUID> {
    override fun save(payment: Payment): Payment {
        val entity = PaymentMapper.toEntity(payment.copy(amount = MonetaryAmount.requirePositiveCents(payment.amount)))
        persist(entity)
        return PaymentMapper.toDomain(entity)
    }

    override fun insertIfAbsent(payment: Payment): Boolean =
        getEntityManager()
            .createNativeQuery(
                """
                INSERT INTO payments (id, invoice_id, amount, paid_at, method, idempotency_key)
                VALUES (:id, :invoiceId, :amount, :paidAt, :method, :idempotencyKey)
                ON CONFLICT (idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING
                """.trimIndent(),
            ).setParameter("id", payment.id.value)
            .setParameter("invoiceId", payment.invoiceId.value)
            .setParameter("amount", MonetaryAmount.requirePositiveCents(payment.amount))
            .setParameter("paidAt", payment.paidAt)
            .setParameter("method", payment.method)
            .setParameter("idempotencyKey", payment.idempotencyKey)
            .executeUpdate() == 1

    override fun findByIdempotencyKey(key: UUID): Payment? = find("idempotencyKey", key).firstResult()?.let(PaymentMapper::toDomain)

    override fun sumPaidForInvoice(invoiceId: InvoiceId): BigDecimal = find("invoiceId", invoiceId.value).list().sumOf { it.amount }

    override fun sumPaidByInvoiceIds(invoiceIds: List<InvoiceId>): Map<InvoiceId, BigDecimal> =
        getEntityManager()
            .createQuery(
                "SELECT p.invoiceId, SUM(p.amount) FROM PaymentJpaEntity p WHERE p.invoiceId IN :ids GROUP BY p.invoiceId",
                Array<Any>::class.java,
            ).setParameter("ids", invoiceIds.map { it.value })
            .resultList
            .associate { InvoiceId(it[0] as UUID) to it[1] as BigDecimal }

    override fun existsForInvoice(invoiceId: InvoiceId): Boolean = count("invoiceId", invoiceId.value) > 0
}
