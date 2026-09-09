package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

data class ProjectAnalysisExecution(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val inputVersion: String,
    val purpose: ProjectAnalysisPurpose,
    val noteId: String?,
    val previousRunId: String?,
) {
    init {
        if (!TSID.isValid(runId) || inputVersion.isBlank()) throw ProjectAnalysisResultInvalidException()
    }
}
