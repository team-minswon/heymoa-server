package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

@Component
class WorkspaceAccessHandler(private val workspaceMemberRepository: WorkspaceMemberRepository) {
    fun requireMember(workspaceId: String, userId: String): WorkspaceMember =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

    fun requireManager(workspaceId: String, userId: String): WorkspaceMember {
        val member = requireMember(workspaceId, userId)
        if (!member.role.canManageWorkspace()) {
            throw WorkspaceAccessDeniedException()
        }
        return member
    }
}
