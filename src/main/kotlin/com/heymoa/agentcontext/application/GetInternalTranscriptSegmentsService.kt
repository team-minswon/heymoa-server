package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 확정 전사를 `sequence` 범위로 넘깁니다. 이 응답이 정본입니다 (내부 API — 인증 주체 없음). */
@Service
class GetInternalTranscriptSegmentsService(private val queryDao: InternalTranscriptSyncQueryDao) {
    /**
     * 경계를 함께 싣습니다. discovery 에만 두면 최근 종료 창 안에 한 번도 못 물어본 회의가
     * 조용히 미완으로 남습니다.
     *
     * 회의가 안 끝났으면 `boundarySequence` 는 `null` 입니다 — `null` 은 「아직 안 끝났다」만
     * 뜻하고, 끝난 회의는 발화가 없어도 `0` 입니다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, after: Long, limit: Int): InternalNoteTranscriptSegments {
        val update = queryDao.findUpdate(noteId) ?: throw NoteNotFoundException()
        return InternalNoteTranscriptSegments(
            segments = queryDao.findSegmentsAfter(noteId, after, limit),
            meetingEnded = update.meetingEnded,
            boundarySequence = update.maxSequence.takeIf { update.meetingEnded },
        )
    }
}
