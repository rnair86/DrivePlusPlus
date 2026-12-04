package org.rnair.driveplusplus.userservice.web.dtos

data class UpdateStudentProfileRequest(
    val firstName: String,
    val lastName: String,
    val phone: String? = null,
    val guardianContact: String? = null,
)
