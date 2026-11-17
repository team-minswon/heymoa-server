package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.stereotype.Component

@Component
class TranscriptSegmentWriteHandler(private val segments: TranscriptSegmentRepository) {
    fun save(segment: TranscriptSegment): TranscriptSegment = segments.save(segment)
}
