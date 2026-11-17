package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class WorkspaceInvitationRow @QueryProjection constructor(
    val invitationId: String,
    val inviteeName: String?,
    val inviteeEmail: String,
    val inviteeImage: String?,
    val role: WorkspaceMemberRole,
    val inviterName: String,
    val createdAt: Instant,
    val expiresAt: Instant,
) {
    fun toProjection(): WorkspaceInvitationProjection = WorkspaceInvitationProjection(
        invitationId = invitationId,
        inviteeName = inviteeName,
        inviteeEmail = inviteeEmail,
        inviteeImage = inviteeImage,
        role = role,
        inviterName = inviterName,
        createdAt = createdAt,
        expiresAt = expiresAt,
    )
}
