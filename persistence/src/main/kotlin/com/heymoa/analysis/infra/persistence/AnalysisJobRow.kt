package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.querydsl.core.annotations.QueryProjection

/** `analysis_jobs` 한 행. DAO 내부에서만 쓰고 항목과 합쳐 [AnalysisResultView]가 된다. */
data class AnalysisJobRow @QueryProjection constructor(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val errorCode: String?,
    val errorMessage: String?,
)
