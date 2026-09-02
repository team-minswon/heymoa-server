package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.TranscriptAnalysisRunStatus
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
