package org.rnair.driveplusplus.userservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema
import org.rnair.driveplusplus.userservice.core.model.AccountStatus
import java.util.UUID

@Schema(requiredProperties = ["userId", "email", "status", "firstName", "lastName", "yearsExperience", "specialties"])
data class InstructorResponse(
    val userId: UUID,
    val email: String,
    val status: AccountStatus,
    val firstName: String,
    val lastName: String,
    val phone: String?,
    val licenseCertNumber: String?,
    val yearsExperience: Int,
    val specialties: List<String>,
    val vehicleAssigned: String?,
)
