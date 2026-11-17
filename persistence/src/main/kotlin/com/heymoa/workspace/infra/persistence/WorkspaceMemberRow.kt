package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceMemberRow @QueryProjection constructor(
    val userId: String,
    val accountName: String,
    val displayName: String?,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
) {
    fun toProjection(): WorkspaceMemberProjection = WorkspaceMemberProjection(
        userId = userId,
        name = displayName ?: accountName,
        email = email,
        image = image,
        role = role,
        joinedAt = joinedAt,
        displayName = displayName,
        accountName = accountName,
    )
}
