package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceMemberQueryDao
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class WorkspaceMemberQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceMemberQueryDao {
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection> =
        select(workspaceMember.workspaceId.eq(workspaceId))

    override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMemberProjection? =
        select(workspaceMember.workspaceId.eq(workspaceId).and(workspaceMember.userId.eq(userId))).singleOrNull()

    override fun findNames(workspaceId: String, userIds: Collection<String>): Map<String, String> {
        if (userIds.isEmpty()) return emptyMap()
        val name = MemberNameExpressions.effective(workspaceMember, user.name)
        return queryFactory
            .select(user.id, name)
            .from(user)
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(workspaceId)))
            .where(user.id.`in`(userIds))
            .fetch()
            .associate { requireNotNull(it.get(user.id)) to requireNotNull(it.get(name)) }
    }

    private fun select(condition: BooleanExpression): List<WorkspaceMemberProjection> = queryFactory
        .select(
            QWorkspaceMemberRow(
                user.id,
                user.name,
                workspaceMember.displayName,
                user.email,
                user.image,
                workspaceMember.role,
                workspaceMember.createdAt,
            ),
        )
        .from(workspaceMember)
        .join(user).on(user.id.eq(workspaceMember.userId))
        .where(condition)
        .orderBy(workspaceMember.createdAt.asc(), workspaceMember.id.asc())
        .fetch()
        .map { it.toProjection() }
}
