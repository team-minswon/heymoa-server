package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    /** [userIds] 중 [workspaceId] 의 멤버인 사람만 한 번에 읽습니다. */
    fun findMemberUserIds(workspaceId: String, userIds: Collection<String>): Set<String>

    fun delete(workspaceMember: WorkspaceMember)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    /** [role] 인 멤버 중 가장 먼저 들어온 사람. 같은 시각이면 id 순입니다. */
    fun findFirstUserIdByRole(workspaceId: String, role: WorkspaceMemberRole): String?
}
