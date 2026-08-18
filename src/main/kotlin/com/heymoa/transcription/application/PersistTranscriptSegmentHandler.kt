package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class PersistTranscriptSegmentHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    /**
     * **좌표를 안 더한다** (APP-417). 토큰이 시각을 들고 오고 스트림 원점이 거기 더해진 뒤라,
     * 여기서 `note_offset_ms` 를 또 더하면 두 번 더해진다.
     */
    @Transactional
    operator fun invoke(command: PersistTranscriptSegmentCommand): TranscriptSegmentResult {
        val session = sessionRepository.findByIdForUpdate(command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        val segment = TranscriptSegment.create(
            command.sessionId,
            session.noteId,
            // 번호도 노트 안에서 이어진다. 클라이언트가 준 세션 내 순서를 안 쓴다.
            segmentRepository.nextSequence(session.noteId),
            command.text,
            command.startedAtMs,
            command.endedAtMs,
            command.tokens,
        )
        return TranscriptSegmentResult.from(segmentRepository.save(segment))
    }
}
