package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.domain.AgentChatMessageRole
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
    val toolEvent: ToolEventResponse?,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatMessageResult): AgentChatMessageResponse = AgentChatMessageResponse(
            role = result.role,
            content = result.content,
            toolEvent = result.toolEvent?.let(ToolEventResponse::from),
            createdAt = result.createdAt,
        )
    }
}
