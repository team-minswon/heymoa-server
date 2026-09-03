package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.operation.ProposalDelta

data class ApplyTranscriptAnalysisRunCommand(
    val noteId: String,
    val runId: String,
    val fromSequence: Long,
    val toSequence: Long,
    val deltas: List<ProposalDelta>,
    val drops: List<TranscriptAnalysisDropReason>,
) {
    val semanticUnitCount: Int
        get() = deltas.sumOf { maxOf(1, it.results.size) }
}
