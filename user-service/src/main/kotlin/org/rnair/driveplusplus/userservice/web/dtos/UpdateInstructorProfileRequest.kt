package org.rnair.driveplusplus.userservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema

data class UpdateInstructorProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String? = null,
    val specialties: List<String>,
    val vehicleAssigned: String? = null,
    @field:Schema(description = "Omit or send null to keep the stored value. Only an admin may change it.")
    val licenseCertNumber: String? = null,
    @field:Schema(description = "Omit or send null to keep the stored value. Only an admin may change it.")
    val yearsExperience: Int? = null,
)
