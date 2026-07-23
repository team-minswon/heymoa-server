package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import java.time.Instant

data class AgentChatMessageResult(
    val role: AgentChatMessageRole,
    val content: String,
    val toolEvent: ToolEventResult?,
    val createdAt: Instant,
) {
    companion object {
        fun from(projection: AgentChatMessageProjection): AgentChatMessageResult = AgentChatMessageResult(
            role = projection.role,
            content = projection.content,
            toolEvent = if (projection.role == AgentChatMessageRole.TOOL) {
                ToolEventResult(
                    // TOOL 메시지는 toolName 필수 — 도메인(AgentChatMessage init)이 보장한다.
                    tool = requireNotNull(projection.toolName),
                    decision = projection.toolDecision,
                    status = projection.toolStatus,
                    url = projection.toolUrl,
                )
            } else {
                null
            },
            createdAt = projection.createdAt,
        )
    }
}
