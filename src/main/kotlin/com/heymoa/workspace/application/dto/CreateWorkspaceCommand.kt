package com.heymoa.workspace.application.dto

data class CreateWorkspaceCommand(
    val userId: String,
    val name: String,
    val description: String?,
)
