package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectQueryDao
import com.heymoa.project.application.dto.ProjectProjection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project

@Repository
class ProjectQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ProjectQueryDao {
    private val projection = QProjectRow(
        project.id,
        project.workspaceId,
        project.name,
        project.description,
        project.createdAt,
        project.updatedAt,
    )

    override fun findAllByWorkspaceId(workspaceId: String): List<ProjectProjection> = queryFactory
        .select(projection)
        .from(project)
        .where(project.workspaceId.eq(workspaceId))
        .orderBy(project.createdAt.desc(), project.id.desc())
        .fetch()
        .map { it.toProjection() }

    override fun findByWorkspaceIdAndProjectId(workspaceId: String, projectId: String): ProjectProjection? =
        queryFactory
            .select(projection)
            .from(project)
            .where(project.workspaceId.eq(workspaceId), project.id.eq(projectId))
            .fetchOne()
            ?.toProjection()
}
