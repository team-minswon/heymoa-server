package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.ScopeQueryDao
import com.heymoa.agentchat.application.dto.QScopeTitleProjection
import com.heymoa.agentchat.application.dto.ScopeTitleProjection
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.project.domain.QProject.Companion.project
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class ScopeQueryDaoImpl(private val queryFactory: JPAQueryFactory) : ScopeQueryDao {
    override fun findNotesWithin(workspaceId: String, noteIds: Collection<String>): List<ScopeTitleProjection> {
        if (noteIds.isEmpty()) return emptyList()
        return queryFactory
            .select(QScopeTitleProjection(noteEntity.id, noteEntity.title))
            .from(noteEntity)
            // 노트는 워크스페이스를 직접 안 들고 프로젝트를 거친다.
            .join(project).on(project.id.eq(noteEntity.projectId))
            .where(noteEntity.id.`in`(noteIds), project.workspaceId.eq(workspaceId))
            .fetch()
    }

    override fun findProjectsWithin(workspaceId: String, projectIds: Collection<String>): List<ScopeTitleProjection> {
        if (projectIds.isEmpty()) return emptyList()
        return queryFactory
            .select(QScopeTitleProjection(project.id, project.name))
            .from(project)
            .where(project.id.`in`(projectIds), project.workspaceId.eq(workspaceId))
            .fetch()
    }
}
