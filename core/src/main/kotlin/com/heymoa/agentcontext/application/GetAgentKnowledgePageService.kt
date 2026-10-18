package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.application.toKnowledgePage
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentKnowledgePageService(
    private val read: ReadAgentKnowledgeHandler,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        projectId: String,
        noteIds: Set<String>?,
        approvalVersion: Long?,
        after: String?,
        limit: Int?,
        currentOnly: Boolean,
        kind: ProposalKind?,
    ): ProjectKnowledgeListResult {
        val size = limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit || (after != null && approvalVersion == null)) {
            throw AgentQueryInvalidException()
        }
        val project = read.project(projectId, approvalVersion)
        if (after != null && !knowledge.itemExists(projectId, after, currentOnly, kind, noteIds)) {
            throw AgentQueryInvalidException()
        }
        val rows = knowledge.itemPage(projectId, currentOnly, after, size + 1, kind, noteIds, false)
        return ProjectKnowledgeListResult(project.approvalVersion, rows.toKnowledgePage(size) { it.reference.itemId })
    }
}
