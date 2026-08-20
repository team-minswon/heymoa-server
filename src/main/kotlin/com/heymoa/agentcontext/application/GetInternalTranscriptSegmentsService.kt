package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 확정 전사를 `sequence` 범위로 넘긴다. 이 응답이 정본이다 (내부 API — 인증 주체 없음). */
@Service
class GetInternalTranscriptSegmentsService {
    // TODO(APP-451): InternalTranscriptSyncQueryDao 를 주입한다. 노트가 없으면 NoteNotFoundException,
    //  발화가 없는 회의의 boundarySequence 는 0 이다.
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, after: Long, limit: Int): InternalNoteTranscriptSegments =
        TODO("APP-451: sequence 범위 조회와 경계 산출")
}
