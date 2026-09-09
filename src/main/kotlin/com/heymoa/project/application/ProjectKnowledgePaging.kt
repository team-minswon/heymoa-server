package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException

internal fun <T> knowledgePage(rows: List<T>, limit: Int, after: String?, id: (T) -> String): ProjectKnowledgePage<T> {
    if (limit !in 1..100) throw ProjectKnowledgePageInvalidException()
    val start = if (after == null) {
        0
    } else {
        val index = rows.indexOfFirst { id(it) == after }
        if (index < 0) throw ProjectKnowledgePageInvalidException()
        index + 1
    }
    val items = rows.drop(start).take(limit)
    val more = start + items.size < rows.size
    return ProjectKnowledgePage(items, more, if (more) id(items.last()) else null)
}
