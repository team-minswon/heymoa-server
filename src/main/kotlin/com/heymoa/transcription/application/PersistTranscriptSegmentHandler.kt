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
    @Transactional
    operator fun invoke(command: PersistTranscriptSegmentCommand): TranscriptSegmentResult {
        val session = sessionRepository.findByIdForUpdate(command.sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        // 좌표를 회의 축으로 옮겨서 저장한다. 조회할 때마다 더하면 한 번 빠뜨렸을 때
        // 조용히 틀린다 — 저장 시점에 한 번만 더한다.
        val offset = session.noteOffsetMs ?: 0
        val segment = TranscriptSegment.create(
            command.sessionId,
            session.noteId,
            // 번호도 노트 안에서 이어진다. 클라이언트가 준 세션 내 순서를 안 쓴다.
            segmentRepository.nextSequence(session.noteId),
            command.text,
            command.startedAtMs + offset,
            command.endedAtMs + offset,
        )
        return TranscriptSegmentResult.from(segmentRepository.save(segment))
    }
}
