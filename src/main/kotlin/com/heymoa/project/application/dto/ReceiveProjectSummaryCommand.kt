package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectSummaryCompletion

data class ReceiveProjectSummaryCommand(
    val execution: ProjectAnalysisExecution,
    val completion: ProjectSummaryCompletion,
    val callbackBody: String,
)
