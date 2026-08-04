package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    fun delete(workspaceMember: WorkspaceMember)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    /** 기본 워크스페이스 재지정 대상 — 그 사용자가 가장 먼저 합류한 다른 워크스페이스. */
    fun findOldestOtherMembership(userId: String, excludedWorkspaceId: String): WorkspaceMember?
}
