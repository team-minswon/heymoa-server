package com.heymoa.shared.application

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

enum class Traffic {
    TEST,
    USER,
    ;

    val wire: String get() = name.lowercase()
}

@Component
class TestTraffic(@Value("\${app.metrics.test-workspace-ids:}") val workspaceIds: Set<String>) {
    fun of(workspaceId: () -> String?): Traffic =
        if (workspaceIds.isNotEmpty() && workspaceId() in workspaceIds) Traffic.TEST else Traffic.USER

    companion object {
        val NONE = TestTraffic(emptySet())
    }
}
