package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResponse(val analysisId: String, val noteId: String, val status: AnalysisJobStatus) {
    companion object {
        fun from(result: AnalysisJobResult): AnalysisResponse = AnalysisResponse(
            analysisId = result.analysisId,
            noteId = result.noteId,
            status = result.status,
        )
    }
}
