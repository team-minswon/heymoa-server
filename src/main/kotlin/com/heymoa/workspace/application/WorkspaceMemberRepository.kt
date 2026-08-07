package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun delete(workspaceMember: WorkspaceMember)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long
}
