package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesQuery
import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesResult
import com.heymoa.agentcontext.application.dto.toCandidatePage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.AgentTaskQueryHandler
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentKnowledgeCandidatesService(
    private val read: ReadAgentKnowledgeHandler,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val tasks: ProjectTaskQueryDao,
    private val filters: AgentTaskQueryHandler,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        requestedBy: String,
        projectId: String,
        noteIds: Set<String>?,
        query: AgentKnowledgeCandidatesQuery,
    ): AgentKnowledgeCandidatesResult {
        val size = query.limit ?: properties.defaultLimit
        val refs = query.references
        if (size !in 1..properties.maxLimit || refs.size > properties.maxCandidates ||
            refs.distinct().size != refs.size ||
            query.afterIndex !in 0..refs.size ||
            (query.taskFilter != null && query.kind != null && query.kind != ProposalKind.ACTION_ITEM)
        ) {
            throw AgentQueryInvalidException()
        }
        val project = read.project(projectId, query.approvalVersion)
        val candidates = refs.drop(query.afterIndex)
        val nodes = if (query.kind == ProposalKind.ACTION_ITEM || query.taskFilter != null) {
            emptyList()
        } else {
            knowledge.rankedNodes(projectId, candidates, query.currentOnly, query.kind, noteIds, size + 1)
        }
        val taskRows = if (query.kind != null && query.kind != ProposalKind.ACTION_ITEM) {
            emptyList()
        } else {
            val filter =
                query.taskFilter?.let { filters.filter(requestedBy, project.workspaceId, it.copy(projectId = null)) }
                    ?: WorkspaceTaskFilter()
            tasks.taskCandidates(
                project.workspaceId,
                filter.copy(projectId = projectId),
                candidates.map { it.itemId },
                size + 1,
                candidates,
            )
        }
        val items = taskRows.map {
            ProjectKnowledgeItem(
                KnowledgeReference(it.taskId, it.revision),
                ProposalKind.ACTION_ITEM,
                it.content,
                true,
                it.taskStatus,
                it.assignee,
                it.due,
                emptyList(),
            )
        }
        val positions = refs.withIndex().associate { it.value to it.index }
        val selected = (nodes + items).sortedBy { positions[it.reference] }.take(size + 1)
        return AgentKnowledgeCandidatesResult(
            project.approvalVersion,
            selected.toCandidatePage(refs, size) {
                it.reference
            },
        )
    }
}
