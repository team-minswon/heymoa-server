package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectAnalysisExecution

data class ReceiveProjectComparisonFailureCommand(val execution: ProjectAnalysisExecution, val callbackBody: String)
