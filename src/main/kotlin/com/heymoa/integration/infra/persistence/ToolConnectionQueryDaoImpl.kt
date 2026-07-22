package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionQueryDao
import com.heymoa.integration.application.dto.QToolConnectionStatusProjection
import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.integration.domain.QToolConnection.Companion.toolConnection
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ToolConnectionQueryDao {
    override fun findStatusesByWorkspaceId(workspaceId: String): List<ToolConnectionStatusProjection> = queryFactory
        .select(
            QToolConnectionStatusProjection(
                toolConnection.provider,
                user.name,
                toolConnection.createdAt,
            ),
        )
        .from(toolConnection)
        .join(user).on(user.id.eq(toolConnection.connectedByUserId))
        .where(toolConnection.workspaceId.eq(workspaceId))
        .orderBy(toolConnection.provider.asc())
        .fetch()
}
