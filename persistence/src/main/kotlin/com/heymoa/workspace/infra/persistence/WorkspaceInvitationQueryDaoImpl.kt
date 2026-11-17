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
                    workspaceInvitation.inviteeEmail,
                    invitee.image,
                    workspaceInvitation.role,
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
