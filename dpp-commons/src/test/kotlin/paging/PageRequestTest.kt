package com.rnair.drivingplusplus.commons.paging

import com.rnair.drivingplusplus.commons.error.ValidationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PageRequestTest {
    @Test
    fun defaultsToTheFirstPageOfTwenty() {
        val request = PageRequest()

        assertEquals(0, request.page)
        assertEquals(20, request.size)
    }

    @Test
    fun acceptsTheSizeLimits() {
        assertEquals(1, PageRequest(size = 1).size)
        assertEquals(100, PageRequest(size = 100).size)
    }

    @Test
    fun rejectsOutOfRangeValues() {
        listOf(0 to 0, 0 to 101, -1 to 20).forEach { (page, size) ->
            val error = assertFailsWith<ValidationException>("page=$page size=$size") { PageRequest(page, size) }

            assertEquals("urn:dpp:invalid-page-request", error.errorType)
        }
    }
}
