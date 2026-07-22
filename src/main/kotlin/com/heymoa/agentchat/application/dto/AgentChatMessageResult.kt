package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import java.time.Instant

data class AgentChatMessageResult(val role: AgentChatMessageRole, val content: String, val createdAt: Instant) {
    companion object {
        fun from(projection: AgentChatMessageProjection): AgentChatMessageResult = AgentChatMessageResult(
            role = projection.role,
            content = projection.content,
            createdAt = projection.createdAt,
        )
    }
}
