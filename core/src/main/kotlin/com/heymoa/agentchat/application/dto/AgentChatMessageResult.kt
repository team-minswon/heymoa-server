package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

data class AgentChatMessageResult(
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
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
