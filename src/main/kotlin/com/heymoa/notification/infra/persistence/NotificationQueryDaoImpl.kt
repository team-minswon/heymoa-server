package com.heymoa.notification.infra.persistence

import com.heymoa.notification.application.NotificationQueryDao
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.QNotificationProjection
import com.heymoa.notification.domain.QNotification.Companion.notification
import com.heymoa.user.domain.QUser
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.heymoa.workspace.domain.QWorkspaceInvitation.Companion.workspaceInvitation
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class NotificationQueryDaoImpl(private val queryFactory: JPAQueryFactory) : NotificationQueryDao {
    override fun findRecentByUserId(userId: String, limit: Long): List<NotificationProjection> {
        val inviter = QUser("inviter")

        return queryFactory
            .select(
                QNotificationProjection(
                    notification.id,
                    notification.type,
                    notification.readAt,
                    notification.createdAt,
                    workspaceInvitation.id,
                    workspaceInvitation.status,
                    workspaceInvitation.role,
                    workspace.id,
                    workspace.name,
                    inviter.name,
                    workspaceInvitation.expiresAt,
                ),
            )
            .from(notification)
            .join(workspaceInvitation).on(workspaceInvitation.id.eq(notification.resourceId))
            .join(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
            .join(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))
            .where(notification.userId.eq(userId))
            .orderBy(notification.createdAt.desc(), notification.id.desc())
            .limit(limit)
            .fetch()
    }

    override fun countUnreadByUserId(userId: String): Long = queryFactory
        .select(notification.count())
        .from(notification)
        .where(notification.userId.eq(userId), notification.readAt.isNull)
        .fetchOne() ?: 0L
}
