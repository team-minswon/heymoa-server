package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetTranscriptSegmentService(private val transcriptSegmentRepository: TranscriptSegmentRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(id: String): TranscriptSegment? = transcriptSegmentRepository.findById(id)
}
