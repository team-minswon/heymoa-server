package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.application.dto.QWorkspaceSummaryProjection
import com.heymoa.workspace.application.dto.WorkspaceSummaryProjection
import com.heymoa.workspace.domain.QWorkspace.Companion.workspace
import com.heymoa.workspace.domain.QWorkspaceMember.Companion.workspaceMember
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceQueryDao {
    /**
     * **정렬 기준은 워크스페이스가 아니라 멤버십의 생성 시각이다.** `workspace.createdAt`으로 정렬하면
     * 남이 오래전에 만든 워크스페이스에 내가 어제 합류해도 그것이 내 목록 맨 위로 온다. 여기서 필요한
     * 것은 「내가 합류한 순서」다.
     */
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

    private fun workspaceSummaryProjection(): QWorkspaceSummaryProjection = QWorkspaceSummaryProjection(
        workspace.id,
        workspace.name,
        workspace.description,
        workspaceMember.role,
        workspace.agentAccessAllowed,
    )
}
