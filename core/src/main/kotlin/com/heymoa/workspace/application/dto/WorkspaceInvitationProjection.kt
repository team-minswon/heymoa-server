package com.heymoa.workspace.application.dto

import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceInvitationProjection @QueryProjection constructor(
    val invitationId: String,
    val inviteeName: String?,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
)
