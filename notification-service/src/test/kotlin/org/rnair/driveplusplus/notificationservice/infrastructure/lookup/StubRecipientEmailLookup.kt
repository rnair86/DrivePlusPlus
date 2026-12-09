package org.rnair.driveplusplus.notificationservice.infrastructure.lookup

import jakarta.annotation.Priority
import jakarta.enterprise.context.ApplicationScoped
import jakarta.enterprise.inject.Alternative
import org.rnair.driveplusplus.notificationservice.core.repository.EmailLookup
import org.rnair.driveplusplus.notificationservice.core.repository.RecipientEmailLookup
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Alternative
@Priority(1)
@ApplicationScoped
class StubRecipientEmailLookup : RecipientEmailLookup {
    val addresses = ConcurrentHashMap<UUID, String>()

    override fun lookup(userId: UUID) = EmailLookup.Found(addresses[userId] ?: "student@example.test")
}
