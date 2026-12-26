package org.rnair.driveplusplus.courseservice.web.dtos

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls

data class UpdateCourseStatusRequest(
    // Without these a missing or null value is read as false, which would deactivate the course.
    @param:JsonProperty(required = true)
    @param:JsonSetter(nulls = Nulls.FAIL)
    val active: Boolean,
)
