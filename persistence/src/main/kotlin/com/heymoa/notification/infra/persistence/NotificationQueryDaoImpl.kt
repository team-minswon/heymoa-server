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

/**
 * 원본을 inner join 하지 않는다(APP-1337). 알림 행을 먼저 고르고 초대 종류에만 초대·워크스페이스·초대자를 outer join 으로 붙인다.
 * 목록과 개수는 [visible] 한 곳에서 같은 기준을 쓴다.
 */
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
                // 초대한 사람은 그 워크스페이스에서 보이는 이름으로 보인다(APP-1204)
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

    /** 초대 알림의 원본. 초대가 아닌 종류는 붙지 않는다(`resource_id` 가 다른 원본의 id 라 우연히 겹쳐도 붙지 않게). */
    private fun <T> JPAQuery<T>.withInvitationSource(): JPAQuery<T> = this
        .leftJoin(workspaceInvitation)
        .on(workspaceInvitation.id.eq(notification.resourceId).and(isInvitation()))
        .leftJoin(workspace).on(workspace.id.eq(workspaceInvitation.workspaceId))
        .leftJoin(inviter).on(inviter.id.eq(workspaceInvitation.inviterUserId))

    /** KSP 가 만든 투영 생성자는 값의 null 허용을 지운 `Map<String, Any>` 를 받는다. 읽는 값은 그대로 null 일 수 있다. */
    @Suppress("UNCHECKED_CAST")
    private fun payload(): Expression<Map<String, Any>> = notification.payload as Expression<Map<String, Any>>

    private fun isInvitation(): BooleanExpression = notification.type.eq(NotificationType.WORKSPACE_INVITATION.name)

    /**
     * 목록과 개수가 함께 쓰는 기준. 이 판이 아는 종류만 고른다 — 모르는 종류(롤백한 판이 남긴 새 종류 등)는 그릴 수 없다.
     * 스키마 표식이 없으면 옛 기준(원본이 다 살아 있는 초대 알림만)이다.
     */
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
}
