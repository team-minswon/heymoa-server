package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectTaskRevisionResult
import com.heymoa.project.domain.KnowledgeTaskStatus
import java.time.Instant

data class ProjectTaskRevisionResponse(
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assigneeText: String?,
    val dueText: String?,
    val ended: Boolean,
    val approvalId: String?,
    val changedBy: String?,
    val changedAt: Instant,
) {
    companion object {
        fun from(result: ProjectTaskRevisionResult) = ProjectTaskRevisionResponse(
            result.revision,
            result.content,
            result.taskStatus,
            result.assigneeText,
            result.dueText,
            result.ended,
            result.approvalId,
            result.changedBy,
            result.changedAt,
        )
    }
}
