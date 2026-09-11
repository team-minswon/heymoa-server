package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.project.presentation.api.dto.CreateProjectTaskRequest.Companion.NOT_BLANK
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

/** 할 일의 값을 통째로 바꿉니다. [revision] 은 읽은 판이고, 그 사이 판이 올랐으면 충돌입니다. */
data class UpdateProjectTaskRequest(
    @field:NotNull @field:Min(1) val revision: Long? = null,
    @field:NotBlank val content: String,
    @field:NotNull val taskStatus: KnowledgeTaskStatus? = null,
    @field:Pattern(regexp = NOT_BLANK) val assigneeText: String? = null,
    @field:Pattern(regexp = NOT_BLANK) val dueText: String? = null,
) {
    fun toCommand(userId: String, workspaceId: String, projectId: String, taskId: String) = UpdateProjectTaskCommand(
        userId,
        workspaceId,
        projectId,
        taskId,
        requireNotNull(revision),
        content,
        requireNotNull(taskStatus),
        assigneeText,
        dueText,
    )
}
