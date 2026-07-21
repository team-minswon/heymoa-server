package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.infra.ai.AgentChatSseClient
import com.heymoa.agentchat.infra.ai.dto.AgentChatMessageApiRequest
import org.springframework.stereotype.Service

/**
 * agent 채팅 메시지 중계: 소유자 검증 → 유저 메시지 tee → 도구 크리덴셜 동봉 → AI SSE passthrough →
 * 정상 종료(message_end) 시 assistant 응답 tee. SSE 스트리밍 동안 DB 트랜잭션을 잡지 않도록
 * tee 저장만 개별 트랜잭션(핸들러)에서 처리한다.
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val agentChatSseClient: AgentChatSseClient,
) {
    fun relay(userId: String, chatId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

        val credentials = toolCredentialsHandler.build(userId)
        val request = AgentChatMessageApiRequest(message, chat.noteId, credentials.credentials)

        val finalContent = agentChatSseClient.stream(chatId, request, onEvent)
        if (finalContent != null) {
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
        }
    }
}
