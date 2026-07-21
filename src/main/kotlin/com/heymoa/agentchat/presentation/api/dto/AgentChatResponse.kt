package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatResult
import java.time.Instant

data class AgentChatResponse(val chatId: String, val noteId: String?, val title: String, val createdAt: Instant) {
    companion object {
        fun from(result: AgentChatResult): AgentChatResponse = AgentChatResponse(
            chatId = result.chatId,
            noteId = result.noteId,
            title = result.title,
            createdAt = result.createdAt,
        )
    }
}
