package com.heymoa.project.presentation.api.dto

import com.heymoa.analysis.presentation.api.dto.AssigneeResponse
import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.Instant
import java.time.LocalDate

data class ProjectTaskResponse(
    val taskId: String,
    val projectId: String,
    val projectName: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
    val externalAgentChange: ExternalAgentChangeResponse?,
) {
    companion object {
        fun from(result: ProjectTaskResult) = ProjectTaskResponse(
            result.taskId,
            result.projectId,
            result.projectName,
            result.revision,
            result.content,
            result.taskStatus,
            result.assignee?.let(AssigneeResponse::from),
            result.due,
            result.externalAgentChange?.let { ExternalAgentChangeResponse(it.connectionName, it.changedAt) },
        )
    }
}

data class ExternalAgentChangeResponse(val connectionName: String?, val changedAt: Instant)
