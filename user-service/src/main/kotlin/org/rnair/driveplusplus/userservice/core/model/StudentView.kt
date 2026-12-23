package org.rnair.driveplusplus.userservice.core.model

/** A student profile with the account fields that reads expose. */
data class StudentView(
    val profile: StudentProfile,
    val email: String,
    val status: AccountStatus,
)
