package com.heymoa.workspace.infra.persistence

import com.heymoa.user.infra.persistence.QUserEntity
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.workspace.infra.persistence.QWorkspaceInvitationEntity.Companion.workspaceInvitationEntity as workspaceInvitation

@Repository
class WorkspaceInvitationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceInvitationQueryDao {
    override fun findPendingByWorkspaceId(workspaceId: String): List<WorkspaceInvitationProjection> {
        val invitee = QUserEntity("invitee")
        val inviter = QUserEntity("inviter")
        val inviterMember = QWorkspaceMemberEntity("inviterMember")

        return queryFactory
            .select(
                QWorkspaceInvitationRow(
                    workspaceInvitation.id,
                    invitee.name,
                    // 이메일은 초대 행이 원본이다 — 미가입자 초대는 조인할 유저가 없다
                    workspaceInvitation.inviteeEmail,
                    invitee.image,
                    workspaceInvitation.role,
                    // 초대한 사람은 이 워크스페이스에서 보이는 이름, 초대받은 사람은 아직 멤버가 아니라 계정 이름이다(APP-1204)
                    MemberNameExpressions.effective(inviterMember, inviter.name),
                    workspaceInvitation.createdAt,
                    workspaceInvitation.expiresAt,
                ),
            )
            .from(workspaceInvitation)
            .leftJoin(invitee).on(invitee.id.eq(workspaceInvitation.inviteeUserId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .leftJoin(inviterMember)
            .on(inviterMember.userId.eq(inviter.id).and(inviterMember.workspaceId.eq(workspaceInvitation.workspaceId)))
            .where(
                workspaceInvitation.workspaceId.eq(workspaceId),
                workspaceInvitation.status.eq(WorkspaceInvitationStatus.PENDING),
            )
            .orderBy(workspaceInvitation.createdAt.desc(), workspaceInvitation.id.desc())
            .fetch()
            .map { it.toProjection() }
    }
}
