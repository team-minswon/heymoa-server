package com.heymoa.project.domain

data class ProjectAnalysisExecution(
    val requestId: String,
    val runId: String,
    val projectId: String,
    val inputVersion: String,
    val purpose: ProjectAnalysisPurpose,
    val noteId: String?,
    val previousRunId: String?,
)
