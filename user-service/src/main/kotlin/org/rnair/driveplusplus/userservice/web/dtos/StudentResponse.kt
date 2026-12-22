package org.rnair.driveplusplus.userservice.web.dtos

import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import java.util.UUID

data class StudentResponse(
    val userId: UUID,
    val email: String,
    val firstName: String,
    val lastName: String,
    val licenseStage: LicenseStage,
)
