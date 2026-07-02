package com.realillust.common.application.pagination

data class PageResult<T>(
    val items: List<T>,
    val hasNext: Boolean,
    val lastCursor: Long?,
) {
    val size: Int get() = items.size

    companion object {
        fun <T> from(
            fetchedItems: List<T>,
            limit: Int,
            cursorIdOf: (T) -> Long,
        ): PageResult<T> {
            val hasNext = fetchedItems.size > limit
            val pageItems = if (hasNext) fetchedItems.take(limit) else fetchedItems
            val lastCursor = if (hasNext && pageItems.isNotEmpty()) cursorIdOf(pageItems.last()) else null

            return PageResult(
                items = pageItems,
                hasNext = hasNext,
                lastCursor = lastCursor,
            )
        }
    }
}
