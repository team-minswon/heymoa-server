package com.heymoa.project.presentation.api.dto

import com.heymoa.analysis.presentation.api.dto.AssigneeResponse
import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskRevisionResponse(
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
    val approvalId: String?,
    val changedBy: String?,
    val changeSource: ProjectTaskChangeSource?,
    val changedAt: Instant,
    val connection: TaskChangeConnectionResponse?,
) {
    companion object {
        fun from(result: ProjectTaskRevisionResult) = ProjectTaskRevisionResponse(
            result.revision,
            result.content,
            result.taskStatus,
            result.assignee?.let(AssigneeResponse::from),
            result.due,
            result.approvalId,
            result.changedBy,
            result.changeSource,
            result.changedAt,
            result.connection?.let { TaskChangeConnectionResponse(it.delegationId, it.name) },
        )
    }
}

data class TaskChangeConnectionResponse(val delegationId: String, val name: String)
