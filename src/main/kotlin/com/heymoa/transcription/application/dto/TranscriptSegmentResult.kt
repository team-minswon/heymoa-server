package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.TranscriptSegment

data class TranscriptSegmentResult(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long?,
    val endedAtMs: Long?,
) {
    companion object {
        fun from(segment: TranscriptSegment): TranscriptSegmentResult = TranscriptSegmentResult(
            requireNotNull(segment.id) { "저장된 확정 전사 ID가 없습니다." },
            segment.transcriptionSessionId,
            segment.sequence,
            segment.text,
            segment.startedAtMs,
            segment.endedAtMs,
        )
    }
}
