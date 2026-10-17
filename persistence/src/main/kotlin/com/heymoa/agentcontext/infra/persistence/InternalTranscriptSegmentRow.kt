package com.heymoa.agentcontext.infra.persistence

import com.heymoa.agentcontext.application.dto.InternalTranscriptSegmentProjection
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [InternalTranscriptSegmentProjection] 으로 나간다. */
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
