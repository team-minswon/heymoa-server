package com.heymoa.agentcontext.application

import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.project.application.AgentTaskQueryHandler
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.ProjectTaskQueryDao
import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.shared.infra.AgentQueryProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentTaskPageService(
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
        limit: Int?,
        after: WorkspaceTaskCursor?,
    ): WorkspaceTaskPage {
        val size = limit ?: properties.defaultLimit
        if (size !in 1..properties.maxLimit) throw AgentQueryInvalidException()
        val scoped = filter.filter(requestedBy, workspaceId, query).copy(projectIds = projectIds)
        return tasks.workspaceTaskPage(workspaceId, scoped, size, after)
    }
}
