package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ListProjectKnowledgeService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        query: ProjectKnowledgeListQuery,
    ): ProjectKnowledgeListResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, query.approvalVersion)
        if (query.afterItemId != null && !dao.itemExists(projectId, query.afterItemId, query.currentOnly, query.kind)) {
            throw ProjectKnowledgePageInvalidException()
        }
        val rows = dao.itemPage(projectId, query.currentOnly, query.afterItemId, query.limit + 1, query.kind)
        return ProjectKnowledgeListResult(
            project.approvalVersion,
            rows.toKnowledgePage(query.limit) { it.reference.itemId },
        )
    }
}
