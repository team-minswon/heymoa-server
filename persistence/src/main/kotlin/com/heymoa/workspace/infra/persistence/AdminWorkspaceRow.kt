package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.AdminWorkspaceProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AdminWorkspaceRow @QueryProjection constructor(
    val workspaceId: String,
    val name: String,
    val createdAt: Instant,
) {
    fun toProjection() = AdminWorkspaceProjection(workspaceId, name, createdAt)
}

data class AdminWorkspaceMemberRow @QueryProjection constructor(
    val workspaceId: String,
    val userId: String,
    val name: String,
    val email: String,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    fun toProjection() = AdminWorkspaceMemberProjection(workspaceId, userId, name, email, role, joinedAt)
}
