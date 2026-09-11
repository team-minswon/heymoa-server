package com.heymoa.project.application.dto

data class CreateProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val content: String,
    val assigneeText: String?,
    val dueText: String?,
)
