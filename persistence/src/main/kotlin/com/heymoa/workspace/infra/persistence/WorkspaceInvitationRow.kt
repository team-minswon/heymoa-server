package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [WorkspaceInvitationProjection] 으로 나간다. */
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
