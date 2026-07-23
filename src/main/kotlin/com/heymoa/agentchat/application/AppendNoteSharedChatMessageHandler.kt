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

    /**
     * TOOL tee만 회의 ACTIVE 게이트를 타지 않는다. 게이트의 목적은 **새 입력·응답 차단**이고
     * TOOL 메시지는 승인·도구 실행이라는 **이미 일어난 사실의 기록**이다 — 승인 직후 회의가 끝나면
     * 외부 시스템 변경은 발생했는데 히스토리에는 아무 흔적이 없는 상태가 된다(감사 불가).
     * 게이트가 없으므로 노트 행 락도 필요 없다(멤버십은 중계 시작 시점에 이미 검증됐다).
     */
    fun appendTool(
        chatId: String,
        content: String,
        toolName: String,
        toolDecision: String?,
        toolStatus: String?,
        toolUrl: String?,
    ) {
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
