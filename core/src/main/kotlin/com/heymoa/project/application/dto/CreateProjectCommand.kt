package com.heymoa.project.application.dto

data class CreateProjectCommand(
    val userId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
)
