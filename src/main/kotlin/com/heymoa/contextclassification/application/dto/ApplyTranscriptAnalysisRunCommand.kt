package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.TranscriptAnalysisDropReason
import com.heymoa.contextclassification.domain.operation.ProposalDelta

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
