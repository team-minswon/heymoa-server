package com.heymoa.transcription.presentation.api.dto

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

/**
 * 커서 뒤에 새로 붙은 발화. 원소의 모양은 `GET /transcript` 의 `segments[]` 와 **같다** —
 * 화면이 두 응답을 한 목록에 이어 붙이므로 다르면 안 맞는다.
 */
data class TranscriptSegmentListResponse(val segments: List<TranscriptResponse.TranscriptSegmentResponse>) {
    companion object {
        fun from(segments: List<TranscriptSegmentProjection>) = TranscriptSegmentListResponse(
            segments.map {
                TranscriptResponse.TranscriptSegmentResponse(
                    segmentId = it.segmentId,
                    sequence = it.sequence,
                    text = it.text,
                    startedAtMs = it.startedAtMs,
                    endedAtMs = it.endedAtMs,
                    speakerLabel = it.speakerLabel,
                    assignedParticipantId = it.assignedParticipantId,
                )
            },
        )
    }
}
