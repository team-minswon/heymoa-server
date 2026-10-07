package com.heymoa.shared.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/** 지표의 `traffic` 태그. 시험 워크스페이스에서 난 것을 사용자 SLI 와 가른다 (APP-755). */
enum class Traffic {
    TEST,
    USER,
    ;

    val wire: String get() = name.lowercase()
}

@Component
class TestTraffic(@Value("\${app.metrics.test-workspace-ids:}") private val workspaceIds: Set<String>) {
    /** 목록이 비어 있으면 [workspaceId] 를 부르지 않는다 — 워크스페이스를 찾는 조회를 건너뛴다. */
    fun of(workspaceId: () -> String?): Traffic =
        if (workspaceIds.isNotEmpty() && workspaceId() in workspaceIds) Traffic.TEST else Traffic.USER

    companion object {
        val NONE = TestTraffic(emptySet())
    }
}
