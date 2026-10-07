package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection

data class WorkspaceSummaryProjection @QueryProjection constructor(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val agentAccessAllowed: Boolean,
)
