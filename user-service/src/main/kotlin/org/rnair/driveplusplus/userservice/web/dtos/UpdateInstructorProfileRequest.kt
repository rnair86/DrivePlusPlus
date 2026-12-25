package org.rnair.driveplusplus.userservice.web.dtos

data class UpdateInstructorProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String? = null,
    val specialties: List<String>,
    val vehicleAssigned: String? = null,
    val licenseCertNumber: String? = null,
    val yearsExperience: Int? = null,
)
