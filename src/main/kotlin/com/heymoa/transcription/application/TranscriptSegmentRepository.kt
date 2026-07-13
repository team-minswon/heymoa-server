package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment

interface TranscriptSegmentRepository {
    fun save(segment: TranscriptSegment): TranscriptSegment

    fun findById(id: String): TranscriptSegment?
}
