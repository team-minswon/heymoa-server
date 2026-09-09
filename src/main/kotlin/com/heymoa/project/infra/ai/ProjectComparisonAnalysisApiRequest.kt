package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.project.domain.ProjectAnalysisPurpose

data class ProjectComparisonAnalysisApiRequest(
    val requestId: String,
    val callbackUrl: String,
    val inputs: Inputs,
    val purpose: ProjectAnalysisPurpose = ProjectAnalysisPurpose.COMPARISON,
    val previousRunId: String? = null,
) {
    data class Inputs(val project: ProjectAnalysisProjectInput, val meeting: JsonNode)
}
