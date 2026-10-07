package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.domain.QWorkspaceMember.Companion.workspaceMember
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceMemberQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceMemberQueryDao {
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection> = queryFactory
        .select(
            QWorkspaceMemberProjection(
                user.id,
                user.name,
                user.email,
                user.image,
                workspaceMember.role,
                workspaceMember.createdAt,
            ),
        )
        .from(workspaceMember)
        .join(user).on(user.id.eq(workspaceMember.userId))
        .where(workspaceMember.workspaceId.eq(workspaceId))
        .orderBy(workspaceMember.createdAt.asc(), workspaceMember.id.asc())
        .fetch()
}
