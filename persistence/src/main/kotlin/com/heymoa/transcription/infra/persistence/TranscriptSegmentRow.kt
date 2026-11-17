package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.querydsl.core.annotations.QueryProjection

data class TranscriptSegmentRow @QueryProjection constructor(
    val segmentId: String,
    val transcriptionSessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val speakerLabel: String?,
    val assignedParticipantId: String?,
) {
    fun toProjection(): TranscriptSegmentProjection = TranscriptSegmentProjection(
        segmentId = segmentId,
        transcriptionSessionId = transcriptionSessionId,
        sequence = sequence,
        text = text,
        startedAtMs = startedAtMs,
        endedAtMs = endedAtMs,
        speakerLabel = speakerLabel,
        assignedParticipantId = assignedParticipantId,
    )
}
