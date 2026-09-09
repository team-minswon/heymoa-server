package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectSummaryCompletion

enum class ProjectSummaryCallbackStatus { TERMINAL }
enum class ProjectSummaryCallbackOutcome { SUCCEEDED, FAILED }

data class ProjectSummaryCallbackRequest(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val noteId: String?,
    val inputVersion: String,
    val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectSummaryCallbackStatus,
    val outcome: ProjectSummaryCallbackOutcome,
    val resultVersion: String?,
    val result: ProjectSummaryResultRequest?,
    val error: Error?,
) {
    init {
        val validOutcome = when (outcome) {
            ProjectSummaryCallbackOutcome.SUCCEEDED -> resultVersion != null && result != null && error == null
            ProjectSummaryCallbackOutcome.FAILED -> resultVersion == null && result == null && error != null
        }
        if (purpose != ProjectAnalysisPurpose.CONCEPT_SUMMARY ||
            !validOutcome
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
    }

    fun toCommand(callbackBody: String) = ReceiveProjectSummaryCommand(
        ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose, noteId, previousRunId),
        when (outcome) {
            ProjectSummaryCallbackOutcome.SUCCEEDED -> ProjectSummaryCompletion.Succeeded(
                requireNotNull(resultVersion),
                requireNotNull(result).toContent(),
            )

            ProjectSummaryCallbackOutcome.FAILED -> ProjectSummaryCompletion.Failed(requireNotNull(error).code)
        },
        callbackBody,
    )

    data class Error(val code: String, val message: String) {
        init {
            if (code.isBlank() || message.isBlank()) throw ProjectAnalysisResultInvalidException()
        }
    }
}
