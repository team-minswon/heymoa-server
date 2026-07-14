package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection

interface WorkspaceQueryDao {
    fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection>

    fun findByWorkspaceIdAndUserId(
        workspaceId: String,
        userId: String,
    ): WorkspaceSummaryProjection?
}
