package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection

interface WorkspaceMemberQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection>

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMemberProjection?

    fun findNames(workspaceId: String, userIds: Collection<String>): Map<String, String>
}
