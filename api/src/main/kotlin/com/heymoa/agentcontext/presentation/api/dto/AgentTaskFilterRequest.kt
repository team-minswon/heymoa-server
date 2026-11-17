package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.shared.domain.KnowledgeTaskStatus
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

data class AgentTaskFilterRequest(
    val projectId: String? = null,
    val status: KnowledgeTaskStatus? = null,
    val assignee: String? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE) val dueBefore: LocalDate? = null,
    val dueMissing: Boolean = false,
    val overdue: Boolean = false,
) {
    fun hasTaskConditions() = status != null || assignee != null || dueBefore != null || dueMissing || overdue

    fun toQuery() = GetAgentTasksService.Query(
        projectId,
        status,
        when (assignee) {
            null -> null
            "me" -> AssigneeQuery.Me
            "none" -> AssigneeQuery.Unassigned
            else -> AssigneeQuery.User(assignee)
        },
        dueBefore,
        dueMissing,
        overdue,
    )
}
