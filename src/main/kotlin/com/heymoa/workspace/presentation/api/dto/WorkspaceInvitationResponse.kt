package com.heymoa.workspace.presentation.api.dto

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceInvitationResponse(
    val invitationId: String,
    val inviteeName: String?,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
) {
    companion object {
        fun from(projection: WorkspaceInvitationProjection): WorkspaceInvitationResponse = WorkspaceInvitationResponse(
            invitationId = projection.invitationId,
            inviteeName = projection.inviteeName,
            inviteeEmail = projection.inviteeEmail,
            inviteeImage = projection.inviteeImage,
            role = projection.role,
            inviterName = projection.inviterName,
            createdAt = projection.createdAt,
            expiresAt = projection.expiresAt,
        )
    }
}

data class WorkspaceInvitationListResponse(val invitations: List<WorkspaceInvitationResponse>)

data class WorkspaceInvitationActionResponse(
    val invitationId: String,
    val workspaceId: String,
    val role: WorkspaceMemberRole,
    val status: WorkspaceInvitationStatus,
) {
    companion object {
        fun from(result: WorkspaceInvitationResult): WorkspaceInvitationActionResponse =
            WorkspaceInvitationActionResponse(
                invitationId = result.invitationId,
                workspaceId = result.workspaceId,
                role = result.role,
                status = result.status,
            )
    }
}
