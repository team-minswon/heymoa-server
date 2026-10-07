package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceMemberResponse(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceMemberProjection): WorkspaceMemberResponse = WorkspaceMemberResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
            image = projection.image,
            role = projection.role,
            joinedAt = projection.joinedAt,
        )
    }
}

data class WorkspaceMemberListResponse(val members: List<WorkspaceMemberResponse>)
