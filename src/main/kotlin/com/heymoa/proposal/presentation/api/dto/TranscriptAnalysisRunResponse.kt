package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.TranscriptAnalysisRunResult
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import java.time.format.DateTimeFormatterBuilder

data class TranscriptAnalysisRunResponse(
    val runId: String,
    val status: TranscriptAnalysisRunStatus,
    val rejectionReason: String?,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: String?,
) {
    companion object {
        fun from(result: TranscriptAnalysisRunResult) = TranscriptAnalysisRunResponse(
            result.runId,
            result.status,
            result.rejectionReason,
            result.appliedOperationCount,
            result.appliedSemanticUnitCount,
            result.appliedAt?.let(APPLIED_AT_FORMAT::format),
        )

        private val APPLIED_AT_FORMAT = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    }
}
