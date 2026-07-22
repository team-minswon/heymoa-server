package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service
import java.time.Instant

/**
 * 노트 공유 챗봇 메시지 중계: 입력 잠금 획득 → USER tee → AI SSE passthrough →
 * 정상 종료 시 ASSISTANT tee, 항상(성공/error/예외) 잠금 해제.
 */
@Service
class RelayNoteSharedChatMessageService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val noteSharedChatLockHandler: NoteSharedChatLockHandler,
    private val userRepository: UserRepository,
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

        val chat = noteSharedChatRepository.findByNoteId(noteId) ?: return
        // 보유자와 무관하게 거부한다 — acquire와 같은 판정이라야 SSE를 연 뒤가 아니라 여기서 409가 나간다.
        if (chat.isLockedAt(Instant.now())) {
            throw ChatLockedException("다른 멤버가 입력 중입니다.")
        }
    }

    fun relay(userId: String, noteId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = noteSharedChatLockHandler.acquire(userId, noteId)
        val chatId = requireNotNull(chat.id)
        val lockGeneration = requireNotNull(chat.lockExpiresAt)

        try {
            val requestedBy = userRepository.findById(userId)?.name ?: throw UserNotFoundException()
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
            terminalEvent?.let { (name, data) -> onEvent(name, data) }
        } finally {
            noteSharedChatLockHandler.release(chatId, userId, lockGeneration)
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
