package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunResult
import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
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
