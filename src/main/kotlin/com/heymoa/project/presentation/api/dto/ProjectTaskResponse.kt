package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.domain.KnowledgeTaskStatus

data class ProjectTaskResponse(
    val taskId: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assigneeText: String?,
    val dueText: String?,
    val current: Boolean,
) {
    companion object {
        fun from(result: ProjectTaskResult) = ProjectTaskResponse(
            result.taskId,
            result.revision,
            result.content,
            result.taskStatus,
            result.assigneeText,
            result.dueText,
            result.current,
        )
    }
}
