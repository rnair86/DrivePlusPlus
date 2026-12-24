package com.rnair.drivingplusplus.commons.paging

import com.rnair.drivingplusplus.commons.error.ValidationException

class InvalidPageRequestException(
    page: Int,
    size: Int,
) : ValidationException("page must be 0 or more and size between 1 and 100, got page=$page size=$size", "urn:dpp:invalid-page-request")

data class PageRequest(
    val page: Int = 0,
    val size: Int = 20,
) {
    init {
        if (page < 0 || size !in 1..100) throw InvalidPageRequestException(page, size)
    }
}

data class PageResult<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalElements: Long,
)
