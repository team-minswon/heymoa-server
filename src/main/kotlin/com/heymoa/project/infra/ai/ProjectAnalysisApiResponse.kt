package com.heymoa.project.infra.ai

import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import io.hypersistence.tsid.TSID

enum class ProjectAnalysisRunStatus { ACCEPTED, RUNNING, TERMINAL }
enum class ProjectAnalysisOutcome { PENDING, SUCCEEDED, FAILED }

data class ProjectAnalysisError(val code: String, val message: String) {
    init {
        if (code.isBlank() || message.isBlank()) throw ProjectAnalysisResultInvalidException()
    }
}

data class ProjectAnalysisApiResponse(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val noteId: String?,
    val inputVersion: String,
    val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisRunStatus,
    val outcome: ProjectAnalysisOutcome,
    val resultVersion: String?,
    val error: ProjectAnalysisError?,
) {
    init {
        val validOutcome = when (outcome) {
            ProjectAnalysisOutcome.PENDING ->
                status != ProjectAnalysisRunStatus.TERMINAL && resultVersion == null &&
                    error == null

            ProjectAnalysisOutcome.SUCCEEDED ->
                status == ProjectAnalysisRunStatus.TERMINAL && resultVersion != null &&
                    TSID.isValid(resultVersion) &&
                    error == null

            ProjectAnalysisOutcome.FAILED ->
                status == ProjectAnalysisRunStatus.TERMINAL && resultVersion == null &&
                    error != null
        }
        if (!validOutcome) throw ProjectAnalysisResultInvalidException()
    }

    fun execution() =
        ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose, noteId, previousRunId)
}
