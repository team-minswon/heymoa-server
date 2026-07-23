package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection

interface WorkspaceInvitationQueryDao {
    fun findPendingByWorkspaceId(workspaceId: String): List<WorkspaceInvitationProjection>
}
