package org.rnair.driveplusplus.courseservice.web.dtos

import org.eclipse.microprofile.openapi.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

data class BatchResponse(
    val id: UUID,
    val courseId: UUID,
    val instructorId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val capacity: Int,
    val status: String,
    @field:Schema(required = true)
    val seatsLeft: Int,
)
