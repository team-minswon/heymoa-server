package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import java.time.Instant

data class InternalTranscriptSegmentsResponse(
    val segments: List<InternalTranscriptSegmentResponse>,
    val meetingEnded: Boolean,
    val boundarySequence: Long?,
) {
    data class InternalTranscriptSegmentResponse(
        val segmentId: String,
        val sequence: Long,
        val text: String,
        /** 정렬 기준으로 쓰지 않습니다. 재연결 drain 때문에 `sequence` 와 어긋날 수 있습니다. */
        val startedAtMs: Long,
        val endedAtMs: Long,
        val finalizedAt: Instant,
        val speakerLabel: String?,
    ) {
        companion object {
            fun from(segment: InternalTranscriptSegmentProjection) = InternalTranscriptSegmentResponse(
                segment.segmentId,
                segment.sequence,
                segment.text,
                segment.startedAtMs,
                segment.endedAtMs,
                segment.finalizedAt,
                segment.speakerLabel,
            )
        }
    }

    companion object {
        fun from(result: InternalNoteTranscriptSegments): InternalTranscriptSegmentsResponse =
            InternalTranscriptSegmentsResponse(
                segments = result.segments.map(InternalTranscriptSegmentResponse::from),
                meetingEnded = result.meetingEnded,
                boundarySequence = result.boundarySequence,
            )
    }
}
