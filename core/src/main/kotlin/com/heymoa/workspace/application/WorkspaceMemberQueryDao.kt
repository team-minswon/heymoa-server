package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection

interface WorkspaceMemberQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection>
}
