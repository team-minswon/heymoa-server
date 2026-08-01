package com.heymoa.note.application

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.domain.MeetingStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 노트를 물리 삭제한다. 전사·요약·채팅은 FK의 `ON DELETE CASCADE`(V18)가 같이 지운다.
 *
 * 되돌릴 수 없다. 복구 요구가 생기면 휴지통으로 승격한다.
 */
@Service
class DeleteNoteService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteRepository: NoteRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, noteId: String) {
        // 비관적 락으로 읽는다 — `StartTranscriptionSessionService`가 같은 락을 잡으므로
        // 상태 확인과 삭제 사이에 회의가 시작되는 경합이 직렬화된다.
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.IN_PROGRESS) throw MeetingInProgressException()
        // 승인 행은 CASCADE가 못 닿는 유일한 자식이다 — 채팅이 지워지기 전에 먼저 지운다.
        val deletedApprovals = toolApprovalRepository.deleteByNoteId(noteId)
        noteRepository.delete(note)
        log.info(
            "노트 삭제 완료: userId={}, noteId={}, meetingStatus={}, deletedApprovals={}",
            userId,
            noteId,
            note.meetingStatus,
            deletedApprovals,
        )
    }
}
