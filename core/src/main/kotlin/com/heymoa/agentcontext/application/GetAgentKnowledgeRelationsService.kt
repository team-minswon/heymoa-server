package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentKnowledgeQuery
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.AgentTaskQueryHandler
import com.heymoa.project.application.ProjectKnowledgeQueryDao
import com.heymoa.project.application.ProjectKnowledgeTraversalHandler
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.KnowledgeTraversalOptions
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentKnowledgeRelationsService(
    private val projects: ProjectRepository,
    private val knowledge: ProjectKnowledgeQueryDao,
    private val traversal: ProjectKnowledgeTraversalHandler,
    private val taskFilter: AgentTaskQueryHandler,
    private val tasks: ProjectTaskQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        requestedBy: String,
        projectId: String,
        noteIds: Set<String>?,
        query: AgentKnowledgeQuery,
    ): ProjectKnowledgeRelationsResult {
        val limit = query.limit ?: properties.defaultLimit
        if (limit !in 1..properties.maxLimit || query.itemIds.size > properties.maxNodes ||
            query.targetItemIds.size > properties.maxCandidates ||
            (query.targetTasks != null && query.targetKind != null && query.targetKind != ProposalKind.ACTION_ITEM)
        ) {
            throw AgentQueryInvalidException()
        }
        val request = ProjectKnowledgeRelationsQuery(
            query.approvalVersion,
            query.itemIds,
            query.direction,
            query.kinds,
            query.hops,
            limit,
            query.currentOnly,
        )
        traversal.requireWithinBudget(request)
        val project = projects.findById(projectId) ?: throw ProjectNotFoundException()
        if (query.approvalVersion != null && query.approvalVersion != project.approvalVersion) {
            throw ProjectKnowledgeConflictException()
        }
        val required = query.itemIds.toSet() + query.targetItemIds
        if (knowledge.existingItemIds(projectId, required, noteIds).size != required.size) {
            throw ProjectKnowledgeItemNotFoundException()
        }
        val filter = query.targetTasks?.let {
            taskFilter.filter(requestedBy, project.workspaceId, it.copy(projectId = null))
        }
        val hasTarget = query.targetItemIds.isNotEmpty() || query.targetKind != null || filter != null
        val match: ((List<ProjectKnowledgeItem>) -> Set<String>)? = if (!hasTarget) {
            null
        } else {
            { items ->
                val eligible = items.filter {
                    (query.targetItemIds.isEmpty() || it.reference.itemId in query.targetItemIds) &&
                        (query.targetKind == null || it.kind == query.targetKind)
                }
                if (filter == null) {
                    eligible.mapTo(mutableSetOf()) { it.reference.itemId }
                } else {
                    val ids = eligible.filter { it.kind == ProposalKind.ACTION_ITEM }.map { it.reference.itemId }
                    tasks.taskCandidates(project.workspaceId, filter.copy(projectId = projectId), ids, ids.size)
                        .mapTo(mutableSetOf()) { it.taskId }
                }
            }
        }
        return traversal.traverse(
            projectId,
            query.itemIds.toSet(),
            request,
            project.approvalVersion,
            KnowledgeTraversalOptions(
                noteIds,
                query.afterRelationId,
                properties.maxNodes,
                properties.maxRelationQueries,
                properties.maxTraversalMillis,
                includeRoots = true,
                stopOnTarget = query.stopOnTarget,
            ),
            match,
        )
    }
}
