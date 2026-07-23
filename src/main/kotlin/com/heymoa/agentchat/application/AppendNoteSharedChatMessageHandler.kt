package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChatMessage
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** 표시용 메시지 tee 저장. relay는 트랜잭션 메서드가 아니므로(AppendAgentChatMessageHandler와 동일하게) 기본 전파로 충분하다. */
@Component
class AppendNoteSharedChatMessageHandler(
    private val noteSharedChatMessageRepository: NoteSharedChatMessageRepository,
    private val noteAccessHandler: NoteAccessHandler,
) {
    /**
     * 회의가 아직 ACTIVE일 때만 저장한다. 확인과 insert가 서로 다른 트랜잭션이면 그 사이 종료·일시정지가
     * 커밋돼 비활성 회의에 메시지가 남으므로, 노트 행 비관적 락을 잡은 한 트랜잭션에서 함께 처리한다 —
     * EndMeetingService·PauseMeetingService도 같은 락을 잡으므로 서로 직렬화된다.
     */
    @Transactional
    fun appendWhileMeetingActive(
        userId: String,
        noteId: String,
        chatId: String,
        role: NoteSharedChatMessageRole,
        authorUserId: String?,
        content: String,
    ) {
        requireMeetingActive(userId, noteId)
        noteSharedChatMessageRepository.save(NoteSharedChatMessage.create(chatId, role, authorUserId, content))
    }

    /** TOOL tee도 ASSISTANT와 같은 회의 ACTIVE 게이트를 탄다 — 비활성 시 미저장(예외로 중계 종료). */
    @Transactional
    fun appendToolWhileMeetingActive(
        userId: String,
        noteId: String,
        chatId: String,
        content: String,
        toolName: String,
        toolDecision: String?,
        toolStatus: String?,
        toolUrl: String?,
    ) {
        requireMeetingActive(userId, noteId)
        noteSharedChatMessageRepository.save(
            NoteSharedChatMessage.createTool(chatId, content, toolName, toolDecision, toolStatus, toolUrl),
        )
    }

    private fun requireMeetingActive(userId: String, noteId: String) {
        if (!noteAccessHandler.requireNoteMemberForUpdate(userId, noteId).isMeetingActive()) {
            throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")
        }
    }
}
