package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectAnalysisExecution

data class ReceiveProjectComparisonCommand(
    val execution: ProjectAnalysisExecution,
    val callbackBody: String,
    val claims: ProjectComparisonClaims?,
)
