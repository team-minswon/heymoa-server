package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectKnowledgeDetailQuery
import com.heymoa.project.application.dto.ProjectKnowledgeDetailResult
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectKnowledgeRelation
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectKnowledgeService(
    private val read: ReadProjectKnowledgeHandler,
    private val dao: ProjectKnowledgeQueryDao,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        itemId: String,
        query: ProjectKnowledgeDetailQuery,
    ): ProjectKnowledgeDetailResult {
        val project = read.requireProject(requestedBy, workspaceId, projectId, query.approvalVersion)
        val item = dao.itemsByIds(projectId, setOf(itemId)).firstOrNull()
            ?: throw ProjectKnowledgeItemNotFoundException()
        return ProjectKnowledgeDetailResult(
            project.approvalVersion,
            item,
            relations(projectId, itemId, query),
            evidence(projectId, itemId, query),
        )
    }

    private fun relations(
        projectId: String,
        itemId: String,
        query: ProjectKnowledgeDetailQuery,
    ): ProjectKnowledgePage<ProjectKnowledgeRelation>? {
        if (query.relationLimit == 0) return null
        // 커서가 이 항목에 닿은 관계가 아니면 거절한다. `id > after` 만 걸면 남의 커서가 첫 페이지를 낸다.
        if (query.afterRelationId != null &&
            !dao.relationOfItemExists(projectId, itemId, query.afterRelationId)
        ) {
            throw ProjectKnowledgePageInvalidException()
        }
        return dao.relationsOfItem(projectId, itemId, query.afterRelationId, query.relationLimit + 1)
            .toKnowledgePage(query.relationLimit) { it.id }
    }

    private fun evidence(
        projectId: String,
        itemId: String,
        query: ProjectKnowledgeDetailQuery,
    ): ProjectKnowledgePage<ProjectKnowledgeEvidence>? {
        if (query.evidenceLimit == 0) return null
        // 합집합을 ID 로 먼저 모은다. 근거 표에 서브쿼리로 걸면 프로젝트의 근거를 전부 훑는다.
        val ids = dao.evidenceIdsOfItem(projectId, itemId)
        if (query.afterEvidenceId != null && query.afterEvidenceId !in ids) {
            throw ProjectKnowledgePageInvalidException()
        }
        return dao.evidenceByIds(projectId, ids, query.afterEvidenceId, query.evidenceLimit + 1)
            .toKnowledgePage(query.evidenceLimit) { it.id }
    }
}
