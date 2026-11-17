package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgePage

internal fun <T> List<T>.toKnowledgePage(limit: Int, id: (T) -> String): ProjectKnowledgePage<T> {
    val items = take(limit)
    val hasMore = size > limit
    return ProjectKnowledgePage(items, hasMore, if (hasMore) id(items.last()) else null)
}
