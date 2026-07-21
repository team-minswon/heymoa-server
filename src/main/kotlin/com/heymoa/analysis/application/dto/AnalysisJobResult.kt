package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisJobResult(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
) {
    companion object {
        fun from(job: AnalysisJob): AnalysisJobResult = AnalysisJobResult(
            analysisId = requireNotNull(job.id) { "저장된 분석 잡 ID가 없습니다." },
            noteId = job.noteId,
            status = job.status,
        )
    }
}
