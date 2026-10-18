package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionQueryDao
import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.integration.infra.persistence.QToolConnectionEntity.Companion.toolConnectionEntity
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class ToolConnectionQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ToolConnectionQueryDao {
    override fun findStatusesByWorkspaceId(workspaceId: String): List<ToolConnectionStatusProjection> = queryFactory
        .select(
            QToolConnectionStatusRow(
                toolConnectionEntity.provider,
                MemberNameExpressions.effective(workspaceMember, user.name),
                toolConnectionEntity.createdAt,
            ),
        )
        .from(toolConnectionEntity)
        .join(user).on(user.id.eq(toolConnectionEntity.connectedByUserId))
        .leftJoin(workspaceMember)
        .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(toolConnectionEntity.workspaceId)))
        .where(toolConnectionEntity.workspaceId.eq(workspaceId))
        .orderBy(toolConnectionEntity.provider.asc())
        .fetch()
        .map { it.toProjection() }
}
