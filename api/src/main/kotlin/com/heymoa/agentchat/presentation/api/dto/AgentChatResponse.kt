package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.domain.AgentChatTitleSource
import java.time.Instant

data class AgentChatResponse(
    val chatId: String,
    val workspaceId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatResult): AgentChatResponse = AgentChatResponse(
            chatId = result.chatId,
            workspaceId = result.workspaceId,
            title = result.title,
            titleSource = result.titleSource,
            createdAt = result.createdAt,
        )
    }
}
