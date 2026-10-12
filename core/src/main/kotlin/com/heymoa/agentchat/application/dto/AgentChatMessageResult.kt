package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

data class AgentChatMessageResult(
    /** 이 행을 만든 턴. 화면이 히스토리와 스트림 백로그의 두 벌을 이 값으로 접는다. */
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
    /**
     * 이 행이 가리키는 범위. USER 행은 붙인 것, ASSISTANT 행은 본 것이고 둘이 같은 모양이다.
     *
     * `title` 이 null 인 항목은 지금은 못 보는 것이다 — 지워졌거나 권한을 잃었다.
     * 둘을 갈라 표시하지 않는다: 갈라 답하면 존재가 샌다.
     */
    val scope: List<ScopeRef>,
    val toolEvent: ToolEventResult?,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: AgentChatMessageProjection, scope: List<ScopeRef>?): AgentChatMessageResult =
            AgentChatMessageResult(
                turnId = projection.turnId,
                role = projection.role,
                content = projection.content,
                scope = scope.orEmpty(),
                toolEvent = if (projection.role == AgentChatMessageRole.TOOL) {
                    ToolEventResult(
                        // TOOL 메시지는 toolName 필수 — 도메인(AgentChatMessage init)이 보장한다.
                        tool = requireNotNull(projection.toolName),
                        decision = projection.toolDecision,
                        status = projection.toolStatus,
                        url = projection.toolUrl,
                        card = projection.toolCard,
                    )
                } else {
                    null
                },
                createdAt = projection.createdAt,
            )
    }
}
