package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class ListProjectKnowledgeService(private val read: ReadProjectKnowledgeHandler) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        query: ProjectKnowledgeListQuery,
    ): ProjectKnowledgeListResult {
        val snapshot = read(requestedBy, workspaceId, projectId, query.approvalVersion)
        val items = snapshot.items.filter { !query.currentOnly || it.current }
        return ProjectKnowledgeListResult(
            snapshot.approvalVersion,
            knowledgePage(items, query.limit, query.afterItemId) {
                it.reference.itemId
            },
        )
    }
}
