package org.rnair.driveplusplus.userservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import java.time.LocalDate

data class UpdateStudentProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String? = null,
    val guardianContact: String? = null,
    @field:Schema(description = "Omit or send null to keep the stored value. Only an admin may change it.")
    val dateOfBirth: LocalDate? = null,
    @field:Schema(description = "Omit or send null to keep the stored value. Only an admin may change it.")
    val licenseStage: LicenseStage? = null,
)
