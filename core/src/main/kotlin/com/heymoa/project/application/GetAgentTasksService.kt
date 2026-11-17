package com.heymoa.project.application

import com.heymoa.project.application.dto.WorkspaceTaskCursor
import com.heymoa.project.application.dto.WorkspaceTaskPage
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

@Service
class GetAgentTasksService(
    private val access: WorkspaceAccessHandler,
    private val queryHandler: AgentTaskQueryHandler,
    private val tasks: ProjectTaskQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        workspaceId: String,
        query: Query,
        limit: Int? = null,
        after: WorkspaceTaskCursor? = null,
    ): WorkspaceTaskPage {
        access.requireMember(workspaceId, userId)
        val filter = queryHandler.filter(userId, workspaceId, query)
        if (after != null && !tasks.taskInScope(workspaceId, query.projectId, after.taskId)) {
            throw ProjectKnowledgePageInvalidException()
        }
        return tasks.workspaceTaskPage(workspaceId, filter, limit, after)
    }

    data class Query(
        val projectId: String?,
        val status: KnowledgeTaskStatus?,
        val assignee: AssigneeQuery?,
        val dueBefore: LocalDate?,
        val dueMissing: Boolean,
        val overdue: Boolean,
    )

    sealed interface AssigneeQuery {
        data object Unassigned : AssigneeQuery

        data object Me : AssigneeQuery

        data class User(val userId: String) : AssigneeQuery
    }
}
