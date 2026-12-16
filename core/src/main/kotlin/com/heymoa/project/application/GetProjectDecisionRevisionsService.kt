package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionRevisionResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectDecisionRevisionsService(
    private val read: ReadProjectKnowledgeHandler,
    private val decisions: ReadProjectDecisionsHandler,
    private val dao: ProjectDecisionQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        decisionId: String,
    ): List<ProjectDecisionRevisionResult> {
        read.requireProject(userId, workspaceId, projectId)
        val decision = decisions.find(projectId, decisionId)
        return dao.revisions(decisionId)
            .map { if (it.changedBy == null) it.copy(changedAt = decision.decidedAt) else it }
            .ifEmpty {
                listOf(ProjectDecisionRevisionResult(decision.revision, decision.content, null, decision.decidedAt))
            }
    }
}
