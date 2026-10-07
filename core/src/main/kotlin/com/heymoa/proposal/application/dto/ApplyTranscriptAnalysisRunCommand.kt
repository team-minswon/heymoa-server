package com.heymoa.proposal.application.dto

import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.operation.ProposalDelta

data class ApplyTranscriptAnalysisRunCommand(
    val noteId: String,
    val runId: String,
    val fromSequence: Long,
    val toSequence: Long,
    val deltas: List<ProposalDelta>,
    val drops: List<TranscriptAnalysisDropReason>,
) {
    init {
        if (fromSequence < 1 || toSequence < fromSequence) {
            throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.SEQUENCE_RANGE_INVALID)
        }
    }

    val semanticUnitCount: Int
        get() = deltas.sumOf { maxOf(1, it.results.size) }
}
