package com.heymoa.project.application.dto

data class UpdateProjectCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val name: String,
    val description: String?,
)
