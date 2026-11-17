package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceMemberProjection(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    val role: WorkspaceMemberRole,
    val joinedAt: Instant,
    val displayName: String? = null,
    val accountName: String = name,
)
