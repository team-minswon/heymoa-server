package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import java.time.Instant

data class AgentChatMessagesResponse(val messages: List<AgentChatMessageResponse>) {
    companion object {
        fun from(results: List<AgentChatMessageResult>): AgentChatMessagesResponse =
            AgentChatMessagesResponse(results.map(AgentChatMessageResponse::from))
    }
}

data class AgentChatMessageResponse(
    val role: AgentChatMessageRole,
    val content: String,
    /** USER 행은 붙인 것, ASSISTANT 행은 본 것. 없으면 빈 배열이다. */
    val scope: List<ScopeRefResponse>,
    val toolEvent: ToolEventResponse?,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatMessageResult): AgentChatMessageResponse = AgentChatMessageResponse(
            role = result.role,
            content = result.content,
            scope = result.scope.map(ScopeRefResponse::from),
            toolEvent = result.toolEvent?.let(ToolEventResponse::from),
            createdAt = result.createdAt,
        )
    }
}

/**
 * 범위 한 조각.
 *
 * **`unavailable` 이 참이면 `title` 이 null 이다** — 지워졌거나 권한을 잃었다. 둘을 갈라
 * 말하지 않는다: 갈라 답하면 「거기 무언가 있었다」가 샌다. 화면도 같은 값으로 접는다.
 */
data class ScopeRefResponse(val kind: ScopeRefKind, val id: String, val title: String?, val unavailable: Boolean) {
    companion object {
        fun from(ref: ScopeRef): ScopeRefResponse =
            ScopeRefResponse(ref.kind, ref.id, ref.title, unavailable = ref.title == null)
    }
}
