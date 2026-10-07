package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetWorkspaceInvitationsService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceInvitationQueryDao: WorkspaceInvitationQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(workspaceId: String, userId: String): List<WorkspaceInvitationProjection> {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        return workspaceInvitationQueryDao.findPendingByWorkspaceId(workspaceId)
    }
}
