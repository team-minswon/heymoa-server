package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import java.time.Instant

data class AgentChatResult(
    val chatId: String,
    val scope: AgentChatScope,
    val workspaceId: String,
    val noteId: String?,
    val title: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(chat: AgentChat): AgentChatResult = AgentChatResult(
            chatId = requireNotNull(chat.id) { "저장된 채팅 ID가 없습니다." },
            scope = chat.scope,
            workspaceId = chat.workspaceId,
            noteId = chat.noteId,
            title = chat.title,
            createdAt = chat.createdAt,
        )
    }
}
