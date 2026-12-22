package com.rnair.drivingplusplus.commons.error

import org.eclipse.microprofile.openapi.annotations.media.Schema

@Schema(name = "ProblemDetail", requiredProperties = ["type", "title", "status", "errors"])
data class ProblemDetail(
    val type: String = "about:blank",
    val title: String,
    val status: Int,
    val detail: String? = null,
    val instance: String? = null,
    val errors: List<FieldError> = emptyList(),
)

@Schema(name = "FieldError", requiredProperties = ["field", "message"])
data class FieldError(
    val field: String,
    val message: String,
)
