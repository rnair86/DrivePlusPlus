package org.rnair.driveplusplus.courseservice.web.dtos

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.annotation.JsonSetter
import com.fasterxml.jackson.annotation.Nulls
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.JsonDeserializer
import com.fasterxml.jackson.databind.annotation.JsonDeserialize

data class UpdateCourseStatusRequest(
    // Jackson reads a missing value, null, "" or 0 as false, which would deactivate the course.
    @param:JsonProperty(required = true)
    @param:JsonSetter(nulls = Nulls.FAIL)
    @param:JsonDeserialize(using = JsonBooleanOnly::class)
    val active: Boolean,
)

class JsonBooleanOnly : JsonDeserializer<Boolean>() {
    // booleanValue fails on any token other than true or false.
    override fun deserialize(
        parser: JsonParser,
        context: DeserializationContext,
    ): Boolean = parser.booleanValue
}
