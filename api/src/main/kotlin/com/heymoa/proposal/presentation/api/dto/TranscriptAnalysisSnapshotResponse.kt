package com.heymoa.proposal.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.proposal.application.dto.TranscriptAnalysisSnapshot

data class TranscriptAnalysisSnapshotResponse(
    val noteId: String,
    val meetingEnded: Boolean,
    val maxSequence: Long,
    val boundarySequence: Long?,
    val batch: TranscriptBatchResponse,
    val beforeSequence: List<TranscriptSnapshotSegmentResponse>,
    val proposals: List<ProposalHeadResponse>,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val language: String? = null,
) {
    companion object {
        fun from(snapshot: TranscriptAnalysisSnapshot) = TranscriptAnalysisSnapshotResponse(
            noteId = snapshot.noteId,
            language = snapshot.language?.code,
            meetingEnded = snapshot.meetingEnded,
            maxSequence = snapshot.maxSequence,
            boundarySequence = snapshot.boundarySequence,
            batch = TranscriptBatchResponse(
                snapshot.afterSequence + 1,
                snapshot.toSequence,
                snapshot.batch.map(TranscriptSnapshotSegmentResponse::from),
            ),
            beforeSequence = snapshot.contextWindow.map(TranscriptSnapshotSegmentResponse::from),
            proposals = snapshot.proposals.map(ProposalHeadResponse::from),
        )
    }
}
