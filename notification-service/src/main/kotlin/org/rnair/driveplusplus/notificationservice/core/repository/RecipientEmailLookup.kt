package org.rnair.driveplusplus.notificationservice.core.repository

import java.util.UUID

sealed interface EmailLookup {
    data class Found(
        val email: String,
    ) : EmailLookup

    data object Missing : EmailLookup

    data object Unavailable : EmailLookup

    data object Rejected : EmailLookup
}

interface RecipientEmailLookup {
    fun lookup(userId: UUID): EmailLookup
}
