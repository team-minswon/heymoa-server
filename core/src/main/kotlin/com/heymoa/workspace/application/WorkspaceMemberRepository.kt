package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun findByWorkspaceIdAndUserIdForShare(workspaceId: String, userId: String): WorkspaceMember?

    fun findMemberUserIds(workspaceId: String, userIds: Collection<String>): Set<String>

    fun delete(workspaceMember: WorkspaceMember)

    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMember>

    fun flush()

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    fun findFirstUserIdByRole(workspaceId: String, role: WorkspaceMemberRole): String?
}
