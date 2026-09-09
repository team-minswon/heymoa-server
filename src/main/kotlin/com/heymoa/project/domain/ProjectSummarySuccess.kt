package com.heymoa.project.domain

data class ProjectSummarySuccess(
    val requestId: String,
    val runId: String,
    val inputVersion: String,
    val resultVersion: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val summary: ProjectSummaryContent,
)
