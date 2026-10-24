package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceInvitationRepository
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class WorkspaceInvitationRepositoryImpl(
    private val workspaceInvitationJpaRepository: WorkspaceInvitationJpaRepository,
) : WorkspaceInvitationRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * **그 자리에서 flush 한다** — `uk_workspace_invitations_pending` 위반이 호출자의 `catch` 안에서 올라와야 하고, 같은
     * 트랜잭션에서 옛 PENDING 을 EXPIRED 로 먼저 쓰고 새 PENDING 을 넣는 순서가 flush 때 INSERT 가 앞서 깨지지 않아야 한다.
     */
    override fun save(invitation: WorkspaceInvitation): WorkspaceInvitation {
        val entity = invitation.id
            ?.let { id -> requireNotNull(workspaceInvitationJpaRepository.findByIdOrNull(id)) { "초대가 없습니다: id=$id" } }
            ?.also { it.reflect(invitation) }
            ?: WorkspaceInvitationEntity.from(invitation)
        return workspaceInvitationJpaRepository.saveAndFlush(entity).toDomain()
    }

    override fun findById(id: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun findByTokenDigestForUpdate(tokenDigest: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByTokenDigestForUpdate(tokenDigest)?.toDomain()

    override fun findPendingForUpdate(workspaceId: String, inviteeEmail: String): WorkspaceInvitation? =
        workspaceInvitationJpaRepository.findByWorkspaceIdAndInviteeEmailAndStatusForUpdate(
            workspaceId,
            inviteeEmail,
            WorkspaceInvitationStatus.PENDING,
        )?.toDomain()

    override fun countCreatedByInviterSince(inviterUserId: String, since: Instant): Long =
        workspaceInvitationJpaRepository.countByInviterUserIdAndCreatedAtGreaterThanEqual(inviterUserId, since)

    override fun countCreatedByInviterForInviteeSince(
        inviterUserId: String,
        inviteeEmail: String,
        since: Instant,
    ): Long = workspaceInvitationJpaRepository.countByInviterUserIdAndInviteeEmailAndCreatedAtGreaterThanEqual(
        inviterUserId,
        inviteeEmail,
        since,
    )

    override fun countCreatedForInviteeSince(inviteeEmail: String, since: Instant): Long =
        workspaceInvitationJpaRepository.countByInviteeEmailAndCreatedAtGreaterThanEqual(inviteeEmail, since)

    override fun findWorkspaceIdById(id: String): String? = workspaceInvitationJpaRepository.findWorkspaceIdById(id)

    override fun findWorkspaceIdByTokenDigest(tokenDigest: String): String? =
        workspaceInvitationJpaRepository.findWorkspaceIdByTokenDigest(tokenDigest)

    override fun expirePendingByWorkspaceId(workspaceId: String, now: Instant): List<String> {
        val invitees = workspaceInvitationJpaRepository.findPendingInviteeUserIds(workspaceId)
        workspaceInvitationJpaRepository.expirePendingByWorkspaceId(workspaceId, now)
        return invitees
    }

    override fun expireAndForgetInvitee(userId: String, inviteeEmail: String, now: Instant): Int {
        val email = WorkspaceInvitation.normalizeEmail(inviteeEmail)
        val expired = workspaceInvitationJpaRepository.expirePendingForInvitee(userId, email, now)
        workspaceInvitationJpaRepository.forgetInviteeEmail(userId, email, now)
        return expired
    }
}
