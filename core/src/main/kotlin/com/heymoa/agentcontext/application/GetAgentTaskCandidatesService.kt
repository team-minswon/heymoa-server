package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.dto.AgentCandidates
import com.heymoa.agentcontext.application.dto.toCandidatePage
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.AgentTaskQueryHandler
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentTaskCandidatesService(
    private val filter: AgentTaskQueryHandler,
    private val tasks: ProjectTaskQueryDao,
    private val properties: AgentQueryProperties,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        requestedBy: String,
        workspaceId: String,
        query: GetAgentTasksService.Query,
        projectIds: Set<String>?,
        candidateIds: List<String>,
        afterCandidateIndex: Int,
        limit: Int?,
    ): AgentCandidates<ProjectTaskResult> {
        val size = limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit || candidateIds.size > properties.maxCandidates ||
            candidateIds.distinct().size != candidateIds.size || afterCandidateIndex !in 0..candidateIds.size
        ) {
            throw AgentQueryInvalidException()
        }
        val scoped = filter.filter(requestedBy, workspaceId, query).copy(projectIds = projectIds)
        val remaining = candidateIds.drop(afterCandidateIndex)
        val rows = tasks.taskCandidates(workspaceId, scoped, remaining, size + 1)
        return rows.toCandidatePage(candidateIds, size) { it.taskId }
    }
}
