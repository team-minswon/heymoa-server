package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.CreateProjectTaskCommand
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern

data class CreateProjectTaskRequest(
    @field:NotBlank val content: String,
    @field:Pattern(regexp = NOT_BLANK) val assigneeText: String? = null,
    @field:Pattern(regexp = NOT_BLANK) val dueText: String? = null,
) {
    fun toCommand(userId: String, workspaceId: String, projectId: String) =
        CreateProjectTaskCommand(userId, workspaceId, projectId, content, assigneeText, dueText)

    companion object {
        /** 담당·기한 원문은 없거나, 있으면 공백만이 아니어야 합니다. */
        const val NOT_BLANK = "(?s).*\\S.*"
    }
}
