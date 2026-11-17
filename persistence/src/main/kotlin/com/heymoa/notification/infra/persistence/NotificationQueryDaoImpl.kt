package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationQueryDao
import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.domain.NotificationType
import com.heymoa.user.infra.persistence.QUserEntity
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity
import com.querydsl.core.types.Expression
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQuery
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import java.time.Instant
import com.heymoa.notification.infra.persistence.QNotificationEntity.Companion.notificationEntity as notification
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity as workspace
import com.heymoa.workspace.infra.persistence.QWorkspaceInvitationEntity.Companion.workspaceInvitationEntity as workspaceInvitation

@Repository
class NotificationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NotificationQueryDao {
    private val inviter = QUserEntity("inviter")
    private val inviterMember = QWorkspaceMemberEntity("inviterMember")

    override fun findRecentByUserId(
        userId: String,
        limit: Long,
        afterCreatedAt: Instant?,
        afterId: String?,
        filter: NotificationFilter,
        withNewTypes: Boolean,
        now: Instant,
    ): List<NotificationProjection> = queryFactory
        .select(
            QNotificationRow(
                notification.id,
                notification.type,
                notification.readAt,
                notification.createdAt,
                payload(),
                workspaceInvitation.id,
                workspaceInvitation.status,
                workspaceInvitation.role,
                workspace.id,
                workspace.name,
                MemberNameExpressions.effective(inviterMember, inviter.name),
                workspaceInvitation.expiresAt,
            ),
        )
        .from(notification)
        .withInvitationSource()
        .leftJoin(inviterMember)
        .on(inviterMember.userId.eq(inviter.id).and(inviterMember.workspaceId.eq(workspace.id)))
        .where(
            notification.userId.eq(userId),
            visible(withNewTypes),
            matches(filter, now),
            olderThan(afterCreatedAt, afterId),
        )
        .orderBy(notification.createdAt.desc(), notification.id.desc())
        .limit(limit)
        .fetch()
        .map { it.toProjection() }

    override fun countUnreadByUserId(userId: String, withNewTypes: Boolean): Long = queryFactory
        .select(notification.count())
        .from(notification)
        .withInvitationSource()
        .where(notification.userId.eq(userId), visible(withNewTypes), notification.readAt.isNull)
        .fetchOne() ?: 0L

    private fun <T> JPAQuery<T>.withInvitationSource(): JPAQuery<T> = this
        .leftJoin(workspaceInvitation)
        .on(workspaceInvitation.id.eq(notification.resourceId).and(isInvitation()))
        .leftJoin(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
        .leftJoin(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))

    /** KSP 가 만든 투영 생성자는 값의 null 허용을 지운 `Map<String, Any>` 를 받습니다. 읽는 값은 null 일 수 있습니다. */
    @Suppress("UNCHECKED_CAST")
    private fun payload(): Expression<Map<String, Any>> = notification.payload as Expression<Map<String, Any>>

    private fun isInvitation(): BooleanExpression = notification.type.eq(NotificationType.WORKSPACE_INVITATION.name)

    private fun visible(withNewTypes: Boolean): BooleanExpression = if (withNewTypes) {
        notification.type.`in`(NotificationType.entries.map { it.name })
    } else {
        isInvitation().and(workspaceInvitation.id.isNotNull).and(workspace.id.isNotNull).and(inviter.id.isNotNull)
    }

    private fun matches(filter: NotificationFilter, now: Instant): BooleanExpression? = when (filter) {
        NotificationFilter.ALL -> null

        NotificationFilter.UNREAD -> notification.readAt.isNull

        NotificationFilter.ACTION_REQUIRED -> isInvitation()
            .and(workspaceInvitation.status.eq(WorkspaceInvitationStatus.PENDING))
            .and(workspaceInvitation.expiresAt.gt(now))
    }

    private fun olderThan(afterCreatedAt: Instant?, afterId: String?): BooleanExpression? {
        if (afterCreatedAt == null || afterId == null) return null
        return notification.createdAt.lt(afterCreatedAt)
            .or(notification.createdAt.eq(afterCreatedAt).and(notification.id.lt(afterId)))
    }
}
