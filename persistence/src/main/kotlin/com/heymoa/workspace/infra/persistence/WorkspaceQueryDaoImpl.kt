package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.workspace.infra.persistence.QWorkspaceEntity.Companion.workspaceEntity as workspace
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

@Repository
class WorkspaceQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceQueryDao {
    override fun findAllByUserId(userId: String): List<WorkspaceSummaryProjection> = queryFactory
        .select(workspaceSummaryProjection())
        .from(workspaceMember)
        .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
        .where(workspaceMember.userId.eq(userId))
        .orderBy(
            workspaceMember.createdAt.asc(),
            workspaceMember.id.asc(),
        )
        .fetch()
        .map { it.toProjection() }

    override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceSummaryProjection? =
        queryFactory
            .select(workspaceSummaryProjection())
            .from(workspaceMember)
            .join(workspace).on(workspace.id.eq(workspaceMember.workspaceId))
            .where(
                workspace.id.eq(workspaceId),
                workspaceMember.userId.eq(userId),
            )
            .fetchOne()
            ?.toProjection()

    private fun workspaceSummaryProjection(): QWorkspaceSummaryRow = QWorkspaceSummaryRow(
        workspace.id,
        workspace.name,
        workspace.description,
        workspaceMember.role,
        workspace.agentAccessAllowed,
    )
}
