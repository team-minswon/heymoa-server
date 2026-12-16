package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionDetail
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectDecisionService(
    private val read: ReadProjectKnowledgeHandler,
    private val decisions: ReadProjectDecisionsHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        projectId: String,
        decisionId: String,
    ): ProjectDecisionDetail {
        read.requireProject(userId, workspaceId, projectId)
        return decisions.detail(projectId, decisionId)
    }
}
