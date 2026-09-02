package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.TranscriptAnalysisSnapshot

data class TranscriptAnalysisSnapshotResponse(
    val noteId: String,
    val meetingEnded: Boolean,
    val maxSequence: Long,
    val boundarySequence: Long?,
    val batch: TranscriptBatchResponse,
    val beforeSequence: List<TranscriptSnapshotSegmentResponse>,
    val proposals: List<ProposalHeadResponse>,
) {
    companion object {
        fun from(snapshot: TranscriptAnalysisSnapshot) = TranscriptAnalysisSnapshotResponse(
            noteId = snapshot.noteId,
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
