package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectQueryDao
import com.heymoa.project.application.dto.ProjectProjection
import com.heymoa.project.application.dto.QProjectProjection
import com.heymoa.project.domain.QProject.Companion.project
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ProjectQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ProjectQueryDao {
    private val projection = QProjectProjection(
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

    override fun findByWorkspaceIdAndProjectId(workspaceId: String, projectId: String): ProjectProjection? =
        queryFactory
            .select(projection)
            .from(project)
            .where(project.workspaceId.eq(workspaceId), project.id.eq(projectId))
            .fetchOne()
}
