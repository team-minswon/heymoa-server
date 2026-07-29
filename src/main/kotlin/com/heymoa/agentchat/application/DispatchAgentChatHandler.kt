package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatKind
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.infra.ai.AgentChatSseClient
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import org.springframework.stereotype.Component

/**
 * AI 요청 조립 + SSE 스트림 조율을 캡슐화한다(Service → Handler → Infra 경계).
 * 정상 종료 시 assistant content, error/미완결은 클라이언트가 null/예외로 신호한다.
 */
@Component
class DispatchAgentChatHandler(private val agentChatSseClient: AgentChatSseClient) {
    fun stream(
        chatId: String,
        scope: AgentChatScope,
        // 기본값을 두지 않는다 — 빠진 값이 AI에서 조용히 personal로 떨어져 공유 챗봇이 도구를 잃는다(APP-290).
        chatKind: AgentChatKind,
        workspaceId: String,
        noteId: String?,
        requestedBy: String,
        message: String,
        toolCredentials: Map<String, String>,
        onLine: () -> Unit = {},
        onEvent: (String, String) -> Unit,
    ): String? {
        val request = AgentChatMessageApiRequest(
            message = message,
            scope = scope.name.lowercase(),
            chatKind = chatKind.name.lowercase(),
            workspaceId = workspaceId,
            noteId = noteId,
            requestedBy = requestedBy,
            toolCredentials = toolCredentials,
        )
        return agentChatSseClient.stream(chatId, request, onLine, onEvent)
    }
}
