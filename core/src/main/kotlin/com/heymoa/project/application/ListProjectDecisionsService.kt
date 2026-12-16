package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionPage
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.domain.ProposalKind
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ListProjectDecisionsService(
    private val read: ReadProjectKnowledgeHandler,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val decisions: ProjectDecisionQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        currentOnly: Boolean,
        after: String?,
        limit: Int,
    ): ProjectDecisionPage {
        read.requireProject(userId, workspaceId, projectId)
        if (after != null && !knowledge.itemExists(projectId, after, currentOnly = false, ProposalKind.DECISION)) {
            throw ProjectKnowledgePageInvalidException()
        }
        val page = knowledge
            .itemPage(projectId, currentOnly, after, limit + 1, ProposalKind.DECISION, withEvidence = false)
            .toKnowledgePage(limit) { it.reference.itemId }
        return ProjectDecisionPage(decisions.describe(projectId, page.items), page.hasMore, page.nextAfterId)
    }
}
