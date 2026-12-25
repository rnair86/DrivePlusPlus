package org.rnair.driveplusplus.userservice.core.model

import org.rnair.driveplusplus.userservice.core.exceptions.NegativeYearsExperienceException

data class InstructorProfile(
    val userId: UserId,
    val firstName: String,
    val lastName: String,
    val phone: String?,
    val licenseCertNumber: String?,
    val yearsExperience: Int = 0,
    val specialties: List<String> = emptyList(),
    val vehicleAssigned: String?,
)

fun requireNonNegativeYearsExperience(years: Int) {
    if (years < 0) throw NegativeYearsExperienceException()
}
