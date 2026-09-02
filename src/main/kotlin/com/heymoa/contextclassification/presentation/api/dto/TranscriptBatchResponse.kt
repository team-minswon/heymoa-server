package com.heymoa.contextclassification.presentation.api.dto

data class TranscriptBatchResponse(
    val fromSequence: Long,
    val toSequence: Long,
    val segments: List<TranscriptSnapshotSegmentResponse>,
)
