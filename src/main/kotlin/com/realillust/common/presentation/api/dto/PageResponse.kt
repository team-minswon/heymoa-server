package com.realillust.common.presentation.api.dto

import com.realillust.common.application.pagination.PageResult

data class PageResponse<T>(
    val items: List<T>,
    val hasNext: Boolean,
    val size: Int,
    val lastCursor: Long?,
) {
    companion object {
        fun <T> from(page: PageResult<T>): PageResponse<T> = PageResponse(
            items = page.items,
            hasNext = page.hasNext,
            size = page.size,
            lastCursor = page.lastCursor,
        )
    }
}
