package com.heymoa.project.application

import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.SERVICE_ZONE
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate

@Component
class AgentTaskQueryHandler(private val projects: ProjectRepository, private val clock: Clock) {
    fun filter(userId: String, workspaceId: String, query: GetAgentTasksService.Query): WorkspaceTaskFilter {
        query.projectId?.let { projects.findByIdAndWorkspaceId(it, workspaceId) ?: throw ProjectNotFoundException() }
        val today = LocalDate.now(clock.withZone(SERVICE_ZONE))
        val (status, dueBefore) = if (query.overdue) {
            KnowledgeTaskStatus.OPEN to minOf(today, query.dueBefore ?: today)
        } else {
            query.status to query.dueBefore
        }
        val assigneeUserId = when (val assignee = query.assignee) {
            AssigneeQuery.Me -> userId
            is AssigneeQuery.User -> assignee.userId
            AssigneeQuery.Unassigned, null -> null
        }
        return WorkspaceTaskFilter(
            projectId = query.projectId,
            status = status,
            unassigned = query.assignee == AssigneeQuery.Unassigned,
            assigneeUserId = assigneeUserId,
            dueBefore = dueBefore,
            dueMissing = query.dueMissing,
        )
    }
}
