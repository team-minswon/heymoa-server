package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisSource
import com.heymoa.analysis.domain.AnalysisStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant
import java.util.*

data class AnalysisListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val analysisId: UUID,
    val status: AnalysisStatus,
    val source: AnalysisSource,
    val apiKeyId: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)
