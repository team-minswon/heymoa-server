package com.heymoa.workspace.application

import com.heymoa.workspace.application.event.WorkspaceMembershipEndedEvent
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeleteWorkspaceService(
    private val memberChange: WorkspaceMemberChangeHandler,
    private val access: WorkspaceAccessHandler,
    private val deletion: WorkspaceDeletionHandler,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, confirmName: String) {
        val workspace = memberChange.lock(workspaceId)
        access.requireAdmin(workspaceId, userId)
        if (confirmName.trim() != workspace.name) throw WorkspaceNameMismatchException()
        deletion.begin(workspace, userId, WorkspaceMembershipEndedEvent.Cause.WORKSPACE_DELETED)
    }
}
