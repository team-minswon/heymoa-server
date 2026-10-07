package com.heymoa.project.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTaskChangeSource
import java.time.LocalDate

data class UpdateProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val taskId: String,
    val expectedRevision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: Assignee?,
    val due: LocalDate?,
    val changeSource: ProjectTaskChangeSource = ProjectTaskChangeSource.MEMBER,
)
