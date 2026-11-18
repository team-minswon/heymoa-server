package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class AdminWorkspaceProjection(val workspaceId: String, val name: String, val createdAt: Instant)

data class AdminWorkspaceMemberProjection(
    val workspaceId: String,
    val userId: String,
    val name: String,
    val email: String,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
)
