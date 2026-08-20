package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.InternalNoteTranscriptSegments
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
        /** 회의 축 좌표다. 정렬 기준으로 쓰지 않는다 — 재연결 drain 때문에 `sequence`와 어긋날 수 있다. */
        val startedAtMs: Long,
        val endedAtMs: Long,
        val finalizedAt: Instant,
        val speakerLabel: String?,
    )

    companion object {
        fun from(result: InternalNoteTranscriptSegments): InternalTranscriptSegmentsResponse =
            InternalTranscriptSegmentsResponse(
                segments = result.segments.map {
                    InternalTranscriptSegmentResponse(
                        segmentId = it.segmentId,
                        sequence = it.sequence,
                        text = it.text,
                        startedAtMs = it.startedAtMs,
                        endedAtMs = it.endedAtMs,
                        finalizedAt = it.finalizedAt,
                        speakerLabel = it.speakerLabel,
                    )
                },
                meetingEnded = result.meetingEnded,
                boundarySequence = result.boundarySequence,
            )
    }
}
