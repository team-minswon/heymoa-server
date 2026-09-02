package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus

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
            applyStatus = when (projection.applyStatus) {
                TranscriptAnalysisRunStatus.APPLIED -> TranscriptAnalysisApplyStatus.APPLIED
                TranscriptAnalysisRunStatus.PARTIAL_RECORDED -> TranscriptAnalysisApplyStatus.PARTIAL_RECORDED
                else -> error("적용 구간에 노출할 수 없는 상태입니다: ${projection.applyStatus}")
            },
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
