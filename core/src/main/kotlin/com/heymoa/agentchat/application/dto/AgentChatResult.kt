package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import java.time.Instant

data class AgentChatResult(
    val chatId: String,
    val workspaceId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val createdAt: Instant,
) {
    companion object {
        fun from(chat: AgentChat): AgentChatResult = AgentChatResult(
            chatId = requireNotNull(chat.id) { "저장된 채팅 ID가 없습니다." },
            workspaceId = chat.workspaceId,
            title = chat.title,
            titleSource = chat.titleSource,
            createdAt = chat.createdAt,
        )
    }
}
