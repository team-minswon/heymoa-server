package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionQueryDao
import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.integration.infra.persistence.QToolConnectionEntity.Companion.toolConnectionEntity
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user

@Repository
class ToolConnectionQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ToolConnectionQueryDao {
    override fun findStatusesByWorkspaceId(workspaceId: String): List<ToolConnectionStatusProjection> = queryFactory
        .select(
            QToolConnectionStatusRow(
                toolConnectionEntity.provider,
                user.name,
                toolConnectionEntity.createdAt,
            ),
        )
        .from(toolConnectionEntity)
        .join(user).on(user.id.eq(toolConnectionEntity.connectedByUserId))
        .where(toolConnectionEntity.workspaceId.eq(workspaceId))
        .orderBy(toolConnectionEntity.provider.asc())
        .fetch()
        .map { it.toProjection() }
}
