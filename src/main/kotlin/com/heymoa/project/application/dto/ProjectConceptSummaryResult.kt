package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.domain.ProjectSummarySuccess

data class ProjectConceptSummaryResult(
    val projectId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    val status: ProjectConceptSummaryStatus,
    val generation: ProjectSummaryGeneration?,
    val result: ProjectSummarySuccess?,
    val stale: Boolean?,
)
