package org.rnair.driveplusplus.userservice.web.dtos

data class UpdateInstructorProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String? = null,
    val specialties: List<String> = emptyList(),
    val vehicleAssigned: String? = null,
)
