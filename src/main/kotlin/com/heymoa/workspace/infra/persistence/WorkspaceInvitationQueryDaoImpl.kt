package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser
import com.heymoa.workspace.application.WorkspaceInvitationQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceInvitationProjection
import com.heymoa.workspace.application.dto.WorkspaceInvitationProjection
import com.heymoa.workspace.domain.QWorkspaceInvitation.Companion.workspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceInvitationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceInvitationQueryDao {
    override fun findPendingByWorkspaceId(workspaceId: String): List<WorkspaceInvitationProjection> {
        val invitee = QUser("invitee")
        val inviter = QUser("inviter")

        return queryFactory
            .select(
                QWorkspaceInvitationProjection(
                    workspaceInvitation.id,
                    invitee.name,
                    // 이메일은 초대 행이 원본이다 — 미가입자 초대는 조인할 유저가 없다
                    workspaceInvitation.inviteeEmail,
                    invitee.image,
                    workspaceInvitation.role,
                    inviter.name,
                    workspaceInvitation.createdAt,
                    workspaceInvitation.expiresAt,
                ),
            )
            .from(workspaceInvitation)
            .leftJoin(invitee).on(invitee.id.eq(workspaceInvitation.inviteeUserId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .where(
                workspaceInvitation.workspaceId.eq(workspaceId),
                workspaceInvitation.status.eq(WorkspaceInvitationStatus.PENDING),
            )
            .orderBy(workspaceInvitation.createdAt.desc(), workspaceInvitation.id.desc())
            .fetch()
    }
}
