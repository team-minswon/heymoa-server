package com.heymoa.proposal.application.dto

import com.heymoa.proposal.application.exception.TranscriptAnalysisSnapshotRangeInvalidException

data class TranscriptAnalysisSnapshotQuery(
    val afterSequence: Long,
    val toSequence: Long,
    val contextFromSequence: Long?,
) {
    init {
        if (afterSequence < 0 || toSequence <= afterSequence ||
            (contextFromSequence != null && (contextFromSequence < 1 || contextFromSequence > afterSequence))
        ) {
            throw TranscriptAnalysisSnapshotRangeInvalidException()
        }
    }
}
