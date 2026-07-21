package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResultView(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val overview: String?,
    val actionItems: String?,
    val insights: String?,
    val errorCode: String?,
    val errorMessage: String?,
) {
    companion object {
        fun from(job: AnalysisJob): AnalysisResultView = AnalysisResultView(
            analysisId = requireNotNull(job.id) { "저장된 분석 잡 ID가 없습니다." },
            noteId = job.noteId,
            status = job.status,
            overview = job.overview,
            actionItems = job.actionItems,
            insights = job.insights,
            errorCode = job.errorCode,
            errorMessage = job.errorMessage,
        )
    }
}
