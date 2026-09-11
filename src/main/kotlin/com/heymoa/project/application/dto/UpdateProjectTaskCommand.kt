package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeTaskStatus

data class UpdateProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val taskId: String,
    val expectedRevision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assigneeText: String?,
    val dueText: String?,
)
