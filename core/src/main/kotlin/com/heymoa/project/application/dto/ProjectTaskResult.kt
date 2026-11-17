package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.ProjectTask
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskResult(
    val taskId: String,
    val projectId: String,
    val projectName: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    val externalAgentChange: ExternalAgentChange? = null,
) {
    companion object {
        fun from(
            task: ProjectTask,
            projectName: String,
            assignees: Map<Assignee, ResolvedAssignee>,
            externalAgentChange: ExternalAgentChange? = null,
        ) = ProjectTaskResult(
            requireNotNull(task.id),
            task.projectId,
            projectName,
            task.revision,
            task.content,
            task.taskStatus,
            task.assignee?.let(assignees::get),
            task.due,
            externalAgentChange,
        )
    }
}

data class ExternalAgentChange(val connectionName: String?, val changedAt: Instant)
