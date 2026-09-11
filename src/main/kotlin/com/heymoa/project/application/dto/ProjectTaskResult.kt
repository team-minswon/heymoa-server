package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.domain.ProjectTask
import java.time.LocalDate

data class ProjectTaskResult(
    val taskId: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
) {
    companion object {
        fun from(task: ProjectTask, assignees: Map<Assignee, ResolvedAssignee>) = ProjectTaskResult(
            requireNotNull(task.id),
            task.revision,
            task.content,
            task.taskStatus,
            task.assignee?.let(assignees::get),
            task.due,
        )
    }
}
