package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationQueryDao
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.domain.NotificationType
import com.heymoa.user.infra.persistence.QUserEntity
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.notification.infra.persistence.QNotificationEntity.Companion.notificationEntity as notification
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity as workspace
import com.heymoa.workspace.infra.persistence.QWorkspaceInvitationEntity.Companion.workspaceInvitationEntity as workspaceInvitation

@Repository
class NotificationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NotificationQueryDao {
    override fun findRecentByUserId(
        userId: String,
        limit: Long,
        afterCreatedAt: Instant?,
        afterId: String?,
    ): List<NotificationProjection> {
        val inviter = QUserEntity("inviter")
        val inviterMember = QWorkspaceMemberEntity("inviterMember")

        return queryFactory
            .select(
                QNotificationRow(
                    notification.id,
                    notification.type,
                    notification.readAt,
                    notification.createdAt,
                    workspaceInvitation.id,
                    workspaceInvitation.status,
                    workspaceInvitation.role,
                    workspace.id,
                    workspace.name,
                    // 초대한 사람은 그 워크스페이스에서 보이는 이름으로 보인다(APP-1204)
                    MemberNameExpressions.effective(inviterMember, inviter.name),
                    workspaceInvitation.expiresAt,
                ),
            )
            .from(notification)
            .join(workspaceInvitation).on(workspaceInvitation.id.eq(notification.resourceId))
            .join(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .leftJoin(inviterMember)
            .on(inviterMember.userId.eq(inviter.id).and(inviterMember.workspaceId.eq(workspace.id)))
            .where(notification.userId.eq(userId), invitationOnly(), olderThan(afterCreatedAt, afterId))
            .orderBy(notification.createdAt.desc(), notification.id.desc())
            .limit(limit)
            .fetch()
            .map { it.toProjection() }
    }

    /**
     * 종류 CHECK 가 없어진 뒤(APP-1332)에는 이 판이 그리지 못하는 종류의 행이 생길 수 있다. 그런 행은 목록에도 개수에도 내지
     * 않는다 — 셀 수 있는 것과 보여줄 수 있는 것이 같아야 한다.
     */
    private fun invitationOnly(): BooleanExpression = notification.type.eq(NotificationType.WORKSPACE_INVITATION.name)

    /**
     * 커서는 **`(createdAt, id)` 복합**이다. 정렬 축이 그 둘이고 `createdAt` 단독은 유일하지
     * 않다 — 초대 여럿을 한 번에 보내면 같은 시각의 알림이 여러 개 생긴다. 한쪽만 비교하면
     * 그중 일부가 조용히 빠진다.
     *
     * 내림차순이므로 「뒤」가 **더 오래된 쪽**이다.
     */
    private fun olderThan(afterCreatedAt: Instant?, afterId: String?): BooleanExpression? {
        if (afterCreatedAt == null || afterId == null) return null
        return notification.createdAt.lt(afterCreatedAt)
            .or(notification.createdAt.eq(afterCreatedAt).and(notification.id.lt(afterId)))
    }

    /**
     * **목록과 같은 조인을 건다.** 전에는 조인 없이 `notifications` 만 셌는데, 목록 쪽은
     * 초대·워크스페이스·초대한 사람을 **inner join** 한다. 그래서 초대나 워크스페이스가 지워진
     * 알림은 **세어지기는 하는데 목록에 안 나오고**, 사람이 읽을 방법이 없으니 **뱃지가
     * 영영 안 꺼진다.** 셀 수 있는 것과 보여줄 수 있는 것이 같아야 한다.
     */
    override fun countUnreadByUserId(userId: String): Long {
        val inviter = QUserEntity("inviter")

        return queryFactory
            .select(notification.count())
            .from(notification)
            .join(workspaceInvitation).on(workspaceInvitation.id.eq(notification.resourceId))
            .join(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .where(notification.userId.eq(userId), invitationOnly(), notification.readAt.isNull)
            .fetchOne() ?: 0L
    }
}
