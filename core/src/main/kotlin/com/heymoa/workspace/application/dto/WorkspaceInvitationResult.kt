package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole

data class WorkspaceInvitationResult(
    val invitationId: String,
    val workspaceId: String,
    val inviteeUserId: String?,
    val role: WorkspaceMemberRole,
    val status: WorkspaceInvitationStatus,
) {
    companion object {
        fun from(invitation: WorkspaceInvitation): WorkspaceInvitationResult = WorkspaceInvitationResult(
            invitationId = requireNotNull(invitation.id) { "저장된 초대 ID가 없습니다." },
            workspaceId = invitation.workspaceId,
            inviteeUserId = invitation.inviteeUserId,
            role = invitation.role,
            status = invitation.status,
        )
    }
}
