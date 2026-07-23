package com.heymoa.agentchat.application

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
            workspaceId = workspaceId,
            noteId = noteId,
            requestedBy = requestedBy,
            toolCredentials = toolCredentials,
        )
        return agentChatSseClient.stream(chatId, request, onLine, onEvent)
    }

    companion object {
        /**
         * web 방향 SSE의 heartbeat 간격 상한(초). 계약값이다 —
         * contracts/agent-chat.web-server.asyncapi.yml `info.description`,
         * contracts/agent-chat-flow.md "heartbeat" 행(server→web 20초 이하).
         * upstream(ai→server) keepalive는 이 서버가 소비해버리므로 web 구간 heartbeat는 따로 발행한다.
         */
        const val WEB_HEARTBEAT_INTERVAL_SECONDS = 20L
    }
}
