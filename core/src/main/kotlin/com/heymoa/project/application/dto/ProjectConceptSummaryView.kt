package com.heymoa.project.application.dto

import com.heymoa.project.domain.ProjectConceptSummaryStatus
import com.heymoa.project.domain.ProjectSummaryGeneration
import com.heymoa.project.domain.ProjectSummarySuccess
import java.time.Instant

data class ProjectConceptSummaryView(
    val status: ProjectConceptSummaryStatus,
    val generation: ProjectSummaryGeneration?,
    val lastSuccess: ProjectSummarySuccess?,
    val generationRequestedAt: Instant? = null,
)
