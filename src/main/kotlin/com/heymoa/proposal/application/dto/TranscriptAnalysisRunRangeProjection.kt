package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import java.time.Instant

data class TranscriptAnalysisRunRangeProjection(
    val runId: String,
    val fromSequence: Long,
    val toSequence: Long,
    val fromStartedAtMs: Long,
    val toEndedAtMs: Long,
    val applyStatus: TranscriptAnalysisRunStatus,
    val rawDeltaSaturated: Boolean,
    val semanticUnitSaturated: Boolean,
    val appliedAt: Instant,
)
