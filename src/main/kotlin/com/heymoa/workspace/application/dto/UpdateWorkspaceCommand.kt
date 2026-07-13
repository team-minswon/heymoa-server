package com.heymoa.workspace.application.dto

data class UpdateWorkspaceCommand(
    val userId: String,
    val workspaceId: String,
    val name: String,
    val description: String?,
)
