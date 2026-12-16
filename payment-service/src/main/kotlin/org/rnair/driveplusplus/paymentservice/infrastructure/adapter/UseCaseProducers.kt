package org.rnair.driveplusplus.paymentservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.paymentservice.application.usecase.ListInvoicesForStudentUseCase
import org.rnair.driveplusplus.paymentservice.core.repository.InvoiceRepository

/** CDI wiring for the non-transactional plain use case; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun listInvoicesForStudentUseCase(repo: InvoiceRepository) = ListInvoicesForStudentUseCase(repo)
}
