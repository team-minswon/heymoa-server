package com.heymoa.proposal.presentation.api.dto

import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.shared.application.formatContextTimestamp
import com.heymoa.shared.domain.TranscriptAnalysisApplyStatus

data class TranscriptAnalysisRunRangeResponse(
    val runId: String,
    val applyStatus: TranscriptAnalysisApplyStatus,
    val fromSequence: Long,
    val toSequence: Long,
    val fromStartedAtMs: Long,
    val toEndedAtMs: Long,
    val rawDeltaSaturated: Boolean,
    val semanticUnitSaturated: Boolean,
    val appliedAt: String,
) {
    companion object {
        fun from(projection: TranscriptAnalysisRunRangeProjection) = TranscriptAnalysisRunRangeResponse(
            runId = projection.runId,
            applyStatus = TranscriptAnalysisApplyStatus.from(projection.applyStatus),
            fromSequence = projection.fromSequence,
            toSequence = projection.toSequence,
            fromStartedAtMs = projection.fromStartedAtMs,
            toEndedAtMs = projection.toEndedAtMs,
            rawDeltaSaturated = projection.rawDeltaSaturated,
            semanticUnitSaturated = projection.semanticUnitSaturated,
            appliedAt = formatContextTimestamp(projection.appliedAt),
        )
    }
}
