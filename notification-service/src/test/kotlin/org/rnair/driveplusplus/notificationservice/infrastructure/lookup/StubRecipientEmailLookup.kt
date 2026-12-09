package org.rnair.driveplusplus.notificationservice.infrastructure.lookup

import jakarta.annotation.Priority
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Alternative
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import java.util.UUID

@Alternative
@Priority(1)
@ApplicationScoped
class StubRecipientEmailLookup : RecipientEmailLookup {
    override fun lookup(userId: UUID) = EmailLookup.Found("student@example.test")
}
