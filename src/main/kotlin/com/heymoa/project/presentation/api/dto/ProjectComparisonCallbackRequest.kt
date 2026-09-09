package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.project.application.dto.ReceiveProjectComparisonCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose
import io.hypersistence.tsid.TSID

data class ProjectComparisonCallbackRequest(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val noteId: String,
    val inputVersion: String,
    @param:JsonProperty(required = true) val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisCallbackStatus,
    val outcome: ProjectAnalysisCallbackOutcome,
    @param:JsonProperty(required = true) val resultVersion: String?,
    @param:JsonProperty(required = true) val result: ProjectComparisonResultRequest?,
    @param:JsonProperty(required = true) val error: ProjectAnalysisErrorRequest?,
) {
    init {
        val validOutcome = when (outcome) {
            ProjectAnalysisCallbackOutcome.SUCCEEDED ->
                result != null && resultVersion != null && TSID.isValid(resultVersion) && error == null

            ProjectAnalysisCallbackOutcome.FAILED -> result == null && resultVersion == null && error != null
        }
        if (purpose != ProjectAnalysisPurpose.COMPARISON || !validOutcome || previousRunId != null) {
            throw ProjectAnalysisResultInvalidException()
        }
    }

    fun toCommand(body: String) = ReceiveProjectComparisonCommand(
        ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose, noteId, previousRunId),
        body,
        result?.claims(),
    )
}
