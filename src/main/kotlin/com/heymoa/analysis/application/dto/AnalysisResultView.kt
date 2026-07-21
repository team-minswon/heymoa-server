package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.querydsl.core.annotations.QueryProjection

data class AnalysisResultView @QueryProjection constructor(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val overview: String?,
    val actionItems: String?,
    val insights: String?,
    val errorCode: String?,
    val errorMessage: String?,
)
