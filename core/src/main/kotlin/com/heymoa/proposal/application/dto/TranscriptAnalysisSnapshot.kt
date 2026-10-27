package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.Language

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
    val language: Language? = null,
)
