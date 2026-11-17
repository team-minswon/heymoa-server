package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class InternalWorkspaceMemberResponse(
    val userId: String,
    val name: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceMemberProjection) = InternalWorkspaceMemberResponse(
            userId = projection.userId,
            name = projection.name,
            image = projection.image,
            role = projection.role,
            joinedAt = projection.joinedAt,
        )
    }
}

data class InternalWorkspaceMemberListResponse(val members: List<InternalWorkspaceMemberResponse>)
