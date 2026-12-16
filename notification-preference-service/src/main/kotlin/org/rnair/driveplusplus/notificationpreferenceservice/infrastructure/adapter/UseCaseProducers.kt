package org.rnair.driveplusplus.notificationpreferenceservice.infrastructure.adapter

import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Produces
import org.rnair.driveplusplus.notificationpreferenceservice.application.usecase.GetPreferenceMatrixUseCase
import org.rnair.driveplusplus.notificationpreferenceservice.core.repository.NotificationPreferenceRepository

/** CDI wiring for the non-transactional plain use case; transactional ones are port adapters. */
@ApplicationScoped
class UseCaseProducers {
    @Produces
    fun getPreferenceMatrixUseCase(repository: NotificationPreferenceRepository) = GetPreferenceMatrixUseCase(repository)
}
