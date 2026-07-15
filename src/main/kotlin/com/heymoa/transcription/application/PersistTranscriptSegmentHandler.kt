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
        val segment = TranscriptSegment.create(
            command.sessionId,
            command.sequence,
            command.text,
            command.startedAtMs,
            command.endedAtMs,
        )
        return TranscriptSegmentResult.from(segmentRepository.save(segment))
    }
}
