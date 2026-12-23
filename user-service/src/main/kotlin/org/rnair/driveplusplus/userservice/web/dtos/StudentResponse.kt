package org.rnair.driveplusplus.userservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import org.rnair.driveplusplus.userservice.core.model.LicenseStage
import java.time.LocalDate
import java.util.UUID

@Schema(requiredProperties = ["userId", "email", "status", "firstName", "lastName", "licenseStage"])
data class StudentResponse(
    val userId: UUID,
    val email: String,
    val status: AccountStatus,
    val firstName: String,
    val lastName: String,
    val phone: String?,
    val dateOfBirth: LocalDate?,
    val guardianContact: String?,
    val licenseStage: LicenseStage,
)
