package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 커서 뒤에 새로 붙은 발화만 읽는다.
 *
 * 전체 조회는 세션·오디오 오브젝트·화자 목록·공백 유도까지 같이 도는데, **셋 다 발화를 안 보는
 * 별도 소스**라 덧붙기에는 필요 없다. 그것만 걷어도 쿼리 여섯이 빠진다.
 *
 * **이 경로로 수렴하지 않는 것이 있다.** 이미 내려간 발화의 화자 지정이 나중에 바뀌는 것은
 * 여기로 안 보인다 — 덧붙기만 본다. 그 수렴은 전체 조회가 계속 맡는다.
 */
@Service
class GetTranscriptSegmentsAfterService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptQueryDao: TranscriptQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
    ): List<TranscriptSegmentProjection> {
        noteAccessHandler.requireNoteMember(userId, noteId)
        return transcriptQueryDao.findAfter(noteId, afterStartedAtMs, afterSequence)
    }
}
