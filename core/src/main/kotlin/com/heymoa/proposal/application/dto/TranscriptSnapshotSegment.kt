package com.heymoa.proposal.application.dto

data class TranscriptSnapshotSegment(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)
