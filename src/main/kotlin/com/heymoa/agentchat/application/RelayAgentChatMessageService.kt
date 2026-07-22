package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service

/**
 * agent 채팅 메시지 중계: 소유자 검증 → 유저 메시지 tee → 도구 크리덴셜 동봉 → AI SSE passthrough →
 * 정상 종료(message_end) 시 assistant 응답 tee. SSE 스트리밍 동안 DB 트랜잭션을 잡지 않도록
 * tee 저장만 개별 트랜잭션(핸들러)에서 처리한다.
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteAccessHandler: NoteAccessHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    /**
     * 스트림을 열기 전 fail-fast 검증(presentation이 Handler를 직접 부르지 않도록 Service가 경유):
     * 소유권 + 노트 채팅이면 현재 워크스페이스 멤버십. SSE를 반쯤 열지 않고 동기 404로 응답하고,
     * 탈퇴한 유저의 메시지가 tee 저장되는 것도 막는다.
     */
    fun requireOwnedChat(userId: String, chatId: String) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        chat.noteId?.let { noteAccessHandler.requireNoteMember(userId, it) }
    }

    fun relay(userId: String, chatId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        // 멤버십 재검증을 포함하는 크리덴셜 빌드를 tee보다 먼저 — fail-fast와 relay 사이에
        // 탈퇴한 유저의 메시지가 히스토리에 남지 않게 한다 (append는 별도 트랜잭션이라 롤백되지 않음).
        val credentials = toolCredentialsHandler.buildForNote(userId, chat.noteId)
        appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

        // 계약(agent-chat-flow): assistant tee(2/2)를 web에 message_end를 넘기기 *전에* 마쳐야
        // web이 완료 직후 히스토리를 재조회해도 응답이 누락되지 않는다. 종료 이벤트를 잠시 보류한다.
        var terminalEvent: Pair<String, String>? = null
        val finalContent = dispatchAgentChatHandler.stream(
            chatId,
            chat.noteId,
            message,
            credentials.credentials,
        ) { name, data ->
            if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
        }
        if (finalContent != null) {
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
        }
        terminalEvent?.let { (name, data) -> onEvent(name, data) }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
