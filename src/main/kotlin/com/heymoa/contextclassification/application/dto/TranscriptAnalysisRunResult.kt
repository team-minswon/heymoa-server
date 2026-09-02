package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
import java.time.Instant

data class TranscriptAnalysisRunResult(
    val runId: String,
    val noteId: String,
    val status: TranscriptAnalysisRunStatus,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: Instant?,
    val dropCount: Int,
    val proposalIds: List<String>,
)
