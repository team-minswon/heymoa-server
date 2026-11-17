package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection

data class WorkspaceSummaryRow @QueryProjection constructor(
    val workspaceId: String,
    val name: String,
    val description: String?,
    val role: WorkspaceMemberRole,
    val agentAccessAllowed: Boolean,
) {
    fun toProjection(): WorkspaceSummaryProjection = WorkspaceSummaryProjection(
        workspaceId = workspaceId,
        name = name,
        description = description,
        role = role,
        agentAccessAllowed = agentAccessAllowed,
    )
}
