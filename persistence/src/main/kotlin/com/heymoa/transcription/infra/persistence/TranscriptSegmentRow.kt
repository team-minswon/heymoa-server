package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [TranscriptSegmentProjection] 으로 나간다. */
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
