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

/**
 * 초대의 JPA 매핑이다. 규칙은 도메인 모델 [WorkspaceInvitation] 이 갖고, 여기는 열과 id 부여만 안다.
 *
 * `uk_workspace_invitations_pending (workspace_id, invitee_email) WHERE status = 'PENDING'` 부분 유니크 인덱스는
 * 마이그레이션에 있고 이 모듈이 그대로 둔다 — 위반은 저장소의 `saveAndFlush` 가 `DataIntegrityViolationException` 으로 올린다.
 */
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. `updatable = false` 인 열은 처음 저장할 때만 쓰인다. */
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
