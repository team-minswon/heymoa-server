package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.project.application.dto.ReceiveProjectComparisonFailureCommand
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisPurpose

data class ProjectComparisonFailureCallbackRequest(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val noteId: String,
    val inputVersion: String,
    val previousRunId: String?,
    val purpose: ProjectAnalysisPurpose,
    val status: ProjectAnalysisCallbackStatus,
    val outcome: ProjectAnalysisCallbackOutcome,
    val resultVersion: String?,
    @param:JsonProperty(required = true) val result: JsonNode?,
    val error: ProjectAnalysisErrorRequest,
) {
    init {
        if (purpose != ProjectAnalysisPurpose.COMPARISON || outcome != ProjectAnalysisCallbackOutcome.FAILED ||
            resultVersion != null || (result != null && !result.isNull) || previousRunId != null
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
    }

    fun toCommand(body: String) = ReceiveProjectComparisonFailureCommand(
        ProjectAnalysisExecution(requestId, runId, projectId, inputVersion, purpose, noteId, previousRunId),
        body,
    )
}
