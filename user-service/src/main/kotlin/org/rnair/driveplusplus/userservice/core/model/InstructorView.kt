package org.rnair.driveplusplus.userservice.core.model

/** An instructor profile with the account fields that reads expose. */
data class InstructorView(
    val profile: InstructorProfile,
    val email: String,
    val status: AccountStatus,
)
