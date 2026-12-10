package org.rnair.driveplusplus.paymentservice.infrastructure.scheduling

import io.quarkus.scheduler.Scheduled
import io.smallrye.common.annotation.RunOnVirtualThread
import jakarta.enterprise.context.ApplicationScoped
import org.rnair.driveplusplus.paymentservice.application.usecase.FindDueReminderInvoicesUseCase
import org.rnair.driveplusplus.paymentservice.application.usecase.MarkOverdueInvoicesUseCase

@ApplicationScoped
class PaymentReminderJob(
    private val findDueReminderInvoicesUseCase: FindDueReminderInvoicesUseCase,
    private val markOverdueInvoicesUseCase: MarkOverdueInvoicesUseCase,
) {
    @Scheduled(every = "1h")
    @RunOnVirtualThread
    fun run() {
        // Reminders run first. Overdue leaves an invoice that has not been reminded, so a lock that
        // hides it from this reminder pass cannot drop the reminder.
        findDueReminderInvoicesUseCase.execute()
        markOverdueInvoicesUseCase.execute()
    }
}
