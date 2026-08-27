package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatResult
import java.time.Instant

/** **`scope` 가 없다.** 대화는 워크스페이스 아래 하나뿐이고, 범위는 턴마다 메시지가 갖는다. */
data class AgentChatResponse(val chatId: String, val workspaceId: String, val title: String, val createdAt: Instant) {
    companion object {
        fun from(result: AgentChatResult): AgentChatResponse = AgentChatResponse(
            chatId = result.chatId,
            workspaceId = result.workspaceId,
            title = result.title,
            createdAt = result.createdAt,
        )
    }
}
