package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionQueryDao
import com.heymoa.integration.application.dto.QToolConnectionStatusProjection
import com.heymoa.integration.application.dto.ToolConnectionStatusProjection
import com.heymoa.integration.domain.QToolConnection.Companion.toolConnection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ToolConnectionQueryDao {
    override fun findStatusesByUserId(userId: String): List<ToolConnectionStatusProjection> = queryFactory
        .select(
            QToolConnectionStatusProjection(
                toolConnection.provider,
                toolConnection.scope,
                toolConnection.createdAt,
            ),
        )
        .from(toolConnection)
        .where(toolConnection.userId.eq(userId))
        .orderBy(toolConnection.provider.asc())
        .fetch()
}
