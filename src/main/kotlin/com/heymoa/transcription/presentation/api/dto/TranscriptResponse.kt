package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import io.swagger.v3.oas.annotations.media.Schema

@Schema(description = "노트 확정 전사")
data class TranscriptResponse(val segments: List<TranscriptSegmentResponse>) {
    data class TranscriptSegmentResponse(
        val segmentId: String,
        val transcriptionSessionId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long?,
        val endedAtMs: Long?,
    ) {
        companion object {
            fun from(projection: TranscriptSegmentProjection): TranscriptSegmentResponse =
                TranscriptSegmentResponse(
                    projection.segmentId,
                    projection.transcriptionSessionId,
                    projection.sequence,
                    projection.text,
                    projection.startedAtMs,
                    projection.endedAtMs,
                )
        }
    }
}
