package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResultResponse(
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
        fun from(view: AnalysisResultView): AnalysisResultResponse = AnalysisResultResponse(
            analysisId = view.analysisId,
            noteId = view.noteId,
            status = view.status,
            overview = view.overview,
            actionItems = view.actionItems,
            insights = view.insights,
            errorCode = view.errorCode,
            errorMessage = view.errorMessage,
        )
    }
}
