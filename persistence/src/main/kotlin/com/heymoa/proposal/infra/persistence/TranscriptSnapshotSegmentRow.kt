package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.TranscriptSnapshotSegment
import com.querydsl.core.annotations.QueryProjection

data class TranscriptSnapshotSegmentRow @QueryProjection constructor(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    fun toProjection(): TranscriptSnapshotSegment =
        TranscriptSnapshotSegment(segmentId, sequence, text, startedAtMs, endedAtMs)
}
