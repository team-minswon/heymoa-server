package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceMemberProjection @QueryProjection constructor(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
)
