package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findById(id: String): WorkspaceMember?

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?
}
