package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import java.time.Instant

data class WorkspaceInvitationProjection(
    val invitationId: String,
    val inviteeName: String?,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)
