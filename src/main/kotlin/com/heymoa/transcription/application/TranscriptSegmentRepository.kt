package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment

interface TranscriptSegmentRepository {
    fun findById(id: String): TranscriptSegment?
}
