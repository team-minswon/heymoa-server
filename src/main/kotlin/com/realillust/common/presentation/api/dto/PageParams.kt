package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.InvalidCursorException
import com.realillust.common.application.pagination.InvalidCursorLimitException

data class PageParams(
    val limit: Int = DEFAULT_LIMIT,
    val cursor: Long? = null,
) {
    fun validatedLimit(): Int {
        if (limit !in MIN_LIMIT..MAX_LIMIT) {
            throw InvalidCursorLimitException()
        }
        return limit
    }

    fun validatedCursor(): Long? {
        if (cursor != null && cursor < 1) {
            throw InvalidCursorException()
        }
        return cursor
    }

    companion object {
        const val MIN_LIMIT = 1
        const val DEFAULT_LIMIT = 50
        const val MAX_LIMIT = 100
    }
}
