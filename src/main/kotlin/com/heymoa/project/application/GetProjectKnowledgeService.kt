package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeDetailQuery
import com.heymoa.project.application.dto.ProjectKnowledgeDetailResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectKnowledgeService(private val read: ReadProjectKnowledgeHandler) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        itemId: String,
        query: ProjectKnowledgeDetailQuery,
    ): ProjectKnowledgeDetailResult {
        val snapshot = read(requestedBy, workspaceId, projectId, query.approvalVersion)
        val item =
            snapshot.items.find { it.reference.itemId == itemId } ?: throw ProjectKnowledgeItemNotFoundException()
        val relations = snapshot.relations.filter { it.source.itemId == itemId || it.target.itemId == itemId }
        val evidenceIds = (item.evidence + relations.flatMap { it.evidence }).toSet()
        val evidence = snapshot.evidence.filter { it.id in evidenceIds }
        return ProjectKnowledgeDetailResult(
            snapshot.approvalVersion,
            item,
            if (query.relationLimit == 0) {
                null
            } else {
                knowledgePage(relations, query.relationLimit, query.afterRelationId) { it.id }
            },
            if (query.evidenceLimit == 0) {
                null
            } else {
                knowledgePage(evidence, query.evidenceLimit, query.afterEvidenceId) { it.id }
            },
        )
    }
}
