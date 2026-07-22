package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.domain.AgentChatScope
import java.time.Instant

data class AgentChatResponse(
    val chatId: String,
    val scope: String,
    val workspaceId: String?,
    val noteId: String?,
    val title: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatResult): AgentChatResponse = AgentChatResponse(
            chatId = result.chatId,
            scope = result.scope.name.lowercase(),
            // 저장 모델은 note scope도 workspaceId를 갖지만(컨텍스트 조회용), 노출 계약은 scope=note면 null이다.
            workspaceId = if (result.scope == AgentChatScope.WORKSPACE) result.workspaceId else null,
            noteId = result.noteId,
            title = result.title,
            createdAt = result.createdAt,
        )
    }
}
