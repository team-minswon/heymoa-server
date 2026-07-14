package com.heymoa.workspace.infra.persistence

import com.heymoa.user.domain.QUser.Companion.user
import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceSummaryProjection
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.heymoa.workspace.domain.QWorkspaceMember.Companion.workspaceMember
import com.querydsl.core.types.dsl.CaseBuilder
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceQueryDao {
    override fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection> {
        val defaultOrder = CaseBuilder().`when`(workspace.id.eq(user.defaultWorkspaceId)).then(0).otherwise(1)

        return queryFactory
            .select(workspaceSummaryProjection())
            .from(workspaceMember)
            .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
            .join(user).on(user.id.eq(workspaceMember.userId))
            .where(workspaceMember.userId.eq(userId))
            .orderBy(
                defaultOrder.asc(),
                workspace.createdAt.asc(),
                workspace.id.asc(),
            )
            .fetch()
    }

    override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceSummaryProjection? =
        queryFactory
            .select(workspaceSummaryProjection())
            .from(workspaceMember)
            .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
            .join(user).on(user.id.eq(workspaceMember.userId))
            .where(
                workspace.id.eq(workspaceId),
                workspaceMember.userId.eq(userId),
            )
            .fetchOne()

    private fun workspaceSummaryProjection(): QWorkspaceSummaryProjection {
        val isDefault = CaseBuilder().`when`(workspace.id.eq(user.defaultWorkspaceId)).then(true).otherwise(false)
        return QWorkspaceSummaryProjection(
            workspace.id,
            workspace.name,
            workspace.description,
            workspaceMember.role,
            isDefault,
        )
    }
}
