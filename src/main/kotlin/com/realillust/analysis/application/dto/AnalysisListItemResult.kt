package com.realillust.analysis.application.dto

import com.querydsl.core.annotations.QueryProjection
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import java.time.Instant
import java.util.UUID

data class AnalysisListItemResult @QueryProjection constructor(
    val cursorId: Long,
    val analysisId: UUID,
    val status: AnalysisStatus,
    val source: AnalysisSource,
    val apiKeyId: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)
