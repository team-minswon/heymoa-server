package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.querydsl.core.annotations.QueryProjection

data class AnalysisJobRow @QueryProjection constructor(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val errorCode: String?,
    val errorMessage: String?,
)
