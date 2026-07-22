package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserNameHandler
import org.springframework.stereotype.Service

/**
 * 노트 공유 챗봇 메시지 중계: 입력 잠금 획득 → USER tee → AI SSE passthrough →
 * 정상 종료 시 ASSISTANT tee, 항상(성공/error/예외) 잠금 해제.
 */
@Service
class RelayNoteSharedChatMessageService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatLockHandler: NoteSharedChatLockHandler,
    private val userNameHandler: UserNameHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val appendNoteSharedChatMessageHandler: AppendNoteSharedChatMessageHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    /**
     * 스트림을 열기 전 fail-fast 조회: 멤버십(404) + ACTIVE(409) + 잠금 가용성(409).
     * 실제 잠금 "획득"은 relay 트랜잭션에서 재검증한다(TOCTOU는 그쪽이 최종 판단).
     */
    fun requireSendable(userId: String, noteId: String) {
        val note = noteAccessHandler.requireNoteMember(userId, noteId)
        if (!note.isMeetingActive()) throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")

        // 획득과 같은 판정을 Handler에 위임한다 — 두 판정이 갈리면 여기서 통과한 요청이
        // SSE를 연 뒤 acquire에서 실패해 계약상 409 JSON 대신 오류로 끝난 스트림이 나간다.
        noteSharedChatLockHandler.requireAcquirable(noteId)
    }

    fun relay(userId: String, noteId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = noteSharedChatLockHandler.acquire(userId, noteId)
        val chatId = requireNotNull(chat.id)
        val lockGeneration = requireNotNull(chat.lockExpiresAt)

        try {
            val requestedBy = userNameHandler.requireName(userId)
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            appendNoteSharedChatMessageHandler.append(chatId, NoteSharedChatMessageRole.USER, userId, message)

            var terminalEvent: Pair<String, String>? = null
            val finalContent = dispatchAgentChatHandler.stream(
                chatId,
                AgentChatScope.NOTE,
                chat.workspaceId,
                noteId,
                requestedBy,
                message,
                credentials.credentials,
            ) { name, data ->
                if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
            }
            if (finalContent != null) {
                appendNoteSharedChatMessageHandler.append(
                    chatId,
                    NoteSharedChatMessageRole.ASSISTANT,
                    null,
                    finalContent,
                )
            }
            // 종료 이벤트보다 먼저 해제한다 — 뒤로 미루면 클라이언트가 message_end 직후 보낸
            // 다음 메시지가 아직 남아 있는 잠금에 걸려 간헐적으로 CHAT_LOCKED가 된다.
            noteSharedChatLockHandler.release(chatId, userId, lockGeneration)
            terminalEvent?.let { (name, data) -> onEvent(name, data) }
        } finally {
            // 실패 경로용 안전망. 위에서 이미 풀었다면 세대가 달라져 no-op이다.
            noteSharedChatLockHandler.release(chatId, userId, lockGeneration)
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
