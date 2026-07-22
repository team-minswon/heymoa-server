package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceMembersService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberQueryDao: WorkspaceMemberQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceMemberProjection> {
        workspaceAccessHandler.requireMember(workspaceId, userId)
        return workspaceMemberQueryDao.findAllByWorkspaceId(workspaceId)
    }
}
