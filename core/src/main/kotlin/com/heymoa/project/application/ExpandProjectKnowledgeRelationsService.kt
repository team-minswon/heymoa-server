package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** 재귀 CTE 를 쓰지 않습니다. Querydsl 이 만드는 JPQL 에 CTE 문법이 없어 홉마다 질의 하나로 돕니다. */
@Service
class ExpandProjectKnowledgeRelationsService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
    private val traversal: ProjectKnowledgeTraversalHandler,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        query: ProjectKnowledgeRelationsQuery,
    ): ProjectKnowledgeRelationsResult {
        traversal.requireWithinBudget(query)
        val project = read.requireProject(requestedBy, workspaceId, projectId, query.approvalVersion)
        val frontier = query.itemIds.toSet()
        if (dao.existingItemIds(projectId, frontier).size != frontier.size) {
            throw ProjectKnowledgeItemNotFoundException()
        }
        return traversal.traverse(projectId, frontier, query, project.approvalVersion)
    }
}
