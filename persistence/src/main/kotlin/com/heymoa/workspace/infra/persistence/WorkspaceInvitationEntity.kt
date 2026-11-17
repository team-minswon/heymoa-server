package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "workspace_invitations")
class WorkspaceInvitationEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val inviterUserId: String,
    @Column(length = 255, nullable = false, updatable = false)
    val inviteeEmail: String,
    @Column(nullable = false, updatable = false)
    val expiresAt: Instant,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val role: WorkspaceMemberRole,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = 64, nullable = false)
    var tokenDigest: String = ""
        protected set

    @Column(length = 13)
    var inviteeUserId: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: WorkspaceInvitationStatus = WorkspaceInvitationStatus.PENDING
        protected set

    @Column
    var emailSentAt: Instant? = null
        protected set

    fun reflect(invitation: WorkspaceInvitation) {
        tokenDigest = invitation.tokenDigest
        inviteeUserId = invitation.inviteeUserId
        status = invitation.status
        emailSentAt = invitation.emailSentAt
    }

    fun toDomain(): WorkspaceInvitation = WorkspaceInvitation.restore(
        id = requireNotNull(id) { "저장되지 않은 초대 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        inviterUserId = inviterUserId,
        inviteeUserId = inviteeUserId,
        inviteeEmail = inviteeEmail,
        tokenDigest = tokenDigest,
        expiresAt = expiresAt,
        role = role,
        status = status,
        emailSentAt = emailSentAt,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(invitation: WorkspaceInvitation): WorkspaceInvitationEntity = WorkspaceInvitationEntity(
            invitation.workspaceId,
            invitation.inviterUserId,
            invitation.inviteeEmail,
            invitation.expiresAt,
            invitation.role,
        ).also { it.reflect(invitation) }
    }
}
