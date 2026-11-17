package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class InternalTranscriptSegmentRow @QueryProjection constructor(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val finalizedAt: Instant,
    val speakerLabel: String?,
    val assignedParticipantId: String? = null,
) {
    fun toProjection(): InternalTranscriptSegmentProjection = InternalTranscriptSegmentProjection(
        segmentId,
        sequence,
        text,
        startedAtMs,
        endedAtMs,
        finalizedAt,
        speakerLabel,
        assignedParticipantId,
    )
}
