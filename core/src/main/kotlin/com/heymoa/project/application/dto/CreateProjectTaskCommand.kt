package com.heymoa.project.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTaskChangeSource
import java.time.LocalDate

data class CreateProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val content: String,
    val assignee: Assignee?,
    val due: LocalDate?,
    val changeSource: ProjectTaskChangeSource = ProjectTaskChangeSource.MEMBER,
    val delegationId: String? = null,
)
