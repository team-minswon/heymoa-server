package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ReceiveProjectSummaryCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectSummaryCompletion

data class ProjectSummaryCallbackRequest(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val noteId: String?,
    val inputVersion: String,
    val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisCallbackStatus,
    val outcome: ProjectAnalysisCallbackOutcome,
    val resultVersion: String?,
    val result: ProjectSummaryResultRequest?,
    val error: ProjectAnalysisErrorRequest?,
) {
    init {
        val validOutcome = when (outcome) {
            ProjectAnalysisCallbackOutcome.SUCCEEDED -> resultVersion != null && result != null && error == null
            ProjectAnalysisCallbackOutcome.FAILED -> resultVersion == null && result == null && error != null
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
            ProjectAnalysisCallbackOutcome.SUCCEEDED -> ProjectSummaryCompletion.Succeeded(
                requireNotNull(resultVersion),
                requireNotNull(result).toContent(),
            )

            ProjectAnalysisCallbackOutcome.FAILED -> ProjectSummaryCompletion.Failed(requireNotNull(error).code)
        },
        callbackBody,
    )
}
