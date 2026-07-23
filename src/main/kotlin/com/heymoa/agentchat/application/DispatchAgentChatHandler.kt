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
         * web 방향 SSE heartbeat의 발행 스로틀(초). 계약이 요구하는 것은 **간격 20초 이하**다 —
         * contracts/agent-chat.web-server.asyncapi.yml `info.description`,
         * contracts/agent-chat-flow.md "heartbeat" 행. upstream keepalive는 서버가 소비하므로
         * web 구간은 따로 발행한다.
         *
         * 스로틀을 계약값(20초)이 아니라 **ai keepalive 간격(15초)보다 작게** 잡는 이유:
         * heartbeat는 upstream 입력 행이 도착할 때만 발행할 수 있다(별도 타이머 스레드 없음).
         * 스로틀이 15초보다 크면 15초 시점의 행은 건너뛰고 30초 시점에야 나가 계약을 어긴다.
         * 이 값이 더 작으면 매 행마다 나가므로 실제 간격 = ai keepalive 간격 = 15초 ≤ 20초다.
         */
        const val WEB_HEARTBEAT_INTERVAL_SECONDS = 10L
    }
}
