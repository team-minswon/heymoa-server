package com.heymoa.contextclassification.application.dto

data class TranscriptAnalysisSnapshot(
    val noteId: String,
    val afterSequence: Long,
    val toSequence: Long,
    val maxSequence: Long,
    val meetingEnded: Boolean,
    val boundarySequence: Long?,
    val contextWindow: List<TranscriptSnapshotSegment>,
    val batch: List<TranscriptSnapshotSegment>,
    val proposals: List<ProposalHeadProjection>,
)
