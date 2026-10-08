package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.TranscriptSnapshotSegment

data class TranscriptSnapshotSegmentResponse(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    companion object {
        fun from(segment: TranscriptSnapshotSegment) = TranscriptSnapshotSegmentResponse(
            segment.segmentId,
            segment.sequence,
            segment.text,
            segment.startedAtMs,
            segment.endedAtMs,
        )
    }
}
