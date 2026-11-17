package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import java.time.Instant

data class TranscriptAnalysisRunResult(
    val runId: String,
    val noteId: String,
    val status: TranscriptAnalysisRunStatus,
    /** 거절 사유 식별자입니다. REJECTED_INVALID 일 때만 있습니다. */
    val rejectionReason: String?,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: Instant?,
    val dropCount: Int,
    val proposalIds: List<String>,
)
