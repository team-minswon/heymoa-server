package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeDetailResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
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
        approvalVersion: Long? = null,
        afterRelationId: String? = null,
        afterEvidenceId: String? = null,
        relationLimit: Int = 50,
        evidenceLimit: Int = 50,
    ): ProjectKnowledgeDetailResult {
        if (relationLimit !in 0..100 || evidenceLimit !in 0..100 ||
            (afterRelationId != null && (approvalVersion == null || relationLimit == 0)) ||
            (afterEvidenceId != null && (approvalVersion == null || evidenceLimit == 0))
        ) {
            throw ProjectKnowledgePageInvalidException()
        }
        val snapshot = read(requestedBy, workspaceId, projectId, approvalVersion)
        val item =
            snapshot.items.find { it.reference.itemId == itemId } ?: throw ProjectKnowledgeItemNotFoundException()
        val relations = snapshot.relations.filter { it.source.itemId == itemId || it.target.itemId == itemId }
        val evidenceIds = (item.evidence + relations.flatMap { it.evidence }).toSet()
        val evidence = snapshot.evidence.filter { it.id in evidenceIds }
        return ProjectKnowledgeDetailResult(
            snapshot.approvalVersion,
            item,
            if (relationLimit == 0) null else knowledgePage(relations, relationLimit, afterRelationId) { it.id },
            if (evidenceLimit == 0) null else knowledgePage(evidence, evidenceLimit, afterEvidenceId) { it.id },
        )
    }
}
