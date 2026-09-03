package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
import java.time.Instant

data class TranscriptAnalysisRunResult(
    val runId: String,
    val noteId: String,
    val status: TranscriptAnalysisRunStatus,
    /** 거절 사유 식별자. REJECTED_INVALID 일 때만 */
    val rejectionReason: String?,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: Instant?,
    val dropCount: Int,
    val proposalIds: List<String>,
)
