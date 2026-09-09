package com.heymoa.project.infra.ai

import com.heymoa.project.domain.ProjectAnalysisPurpose

data class ProjectSummaryAnalysisApiRequest(
    val requestId: String,
    val callbackUrl: String,
    val inputs: Inputs,
    val purpose: ProjectAnalysisPurpose = ProjectAnalysisPurpose.CONCEPT_SUMMARY,
    val previousRunId: String? = null,
) {
    data class Inputs(val project: ProjectAnalysisProjectInput, val meeting: Nothing? = null)
}
