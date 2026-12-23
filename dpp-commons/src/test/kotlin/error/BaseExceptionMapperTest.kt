package com.rnair.drivingplusplus.commons.error

import kotlin.test.Test
import kotlin.test.assertEquals

class BaseExceptionMapperTest {
    private val mapper = object : BaseExceptionMapper() {}

    private class Missing : NotFoundException("missing")

    private class Clash(
        errorType: String,
    ) : ConflictException("clash", errorType)

    private class PlainClash : ConflictException("clash")

    private class Invalid(
        errorType: String,
    ) : ValidationException("invalid", errorType)

    private class MissingWithType(
        errorType: String,
    ) : NotFoundException("missing", errorType)

    private fun map(e: RuntimeException): ProblemDetail {
        val response = mapper.toResponse(e)
        val problem = response.entity as ProblemDetail
        assertEquals(response.status, problem.status)
        return problem
    }

    @Test
    fun exceptionWithoutErrorTypeMapsToAboutBlank() {
        assertEquals("about:blank", map(Missing()).type)
        assertEquals("about:blank", map(PlainClash()).type)
    }

    @Test
    fun customErrorTypeIsReturnedWithTheMatchingStatus() {
        assertEquals(
            ProblemDetail(type = "urn:dpp:example", title = "Error", status = 409, detail = "clash"),
            map(Clash("urn:dpp:example")),
        )
        assertEquals(
            ProblemDetail(type = "urn:dpp:invalid", title = "Error", status = 422, detail = "invalid"),
            map(Invalid("urn:dpp:invalid")),
        )
        assertEquals(
            ProblemDetail(type = "urn:dpp:missing", title = "Error", status = 404, detail = "missing"),
            map(MissingWithType("urn:dpp:missing")),
        )
    }

    @Test
    fun unexpectedExceptionMapsToAboutBlank() {
        assertEquals("about:blank", map(IllegalStateException("boom")).type)
    }
}
