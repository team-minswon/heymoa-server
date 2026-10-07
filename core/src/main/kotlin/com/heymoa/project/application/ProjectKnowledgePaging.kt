package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgePage

/**
 * 한 개 더 읽어 온 행 목록을 페이지로 접는다. **DB 가 자른 결과를 받는다** — 예전에는 프로젝트 전체를
 * 읽고 여기서 커서 위치를 찾아 잘랐고, 그래서 페이지 하나를 내려고 매번 전부를 메모리에 올렸다.
 */
internal fun <T> List<T>.toKnowledgePage(limit: Int, id: (T) -> String): ProjectKnowledgePage<T> {
    val items = take(limit)
    val hasMore = size > limit
    return ProjectKnowledgePage(items, hasMore, if (hasMore) id(items.last()) else null)
}
