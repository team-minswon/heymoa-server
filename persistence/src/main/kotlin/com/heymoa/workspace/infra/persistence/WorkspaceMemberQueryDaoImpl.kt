package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class WorkspaceMemberQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceMemberQueryDao {
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection> = queryFactory
        .select(
            QWorkspaceMemberRow(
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
        .map { it.toProjection() }
}
