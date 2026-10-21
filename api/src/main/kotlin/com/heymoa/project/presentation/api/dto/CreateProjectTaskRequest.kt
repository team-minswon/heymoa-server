package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.presentation.api.dto.AssigneeRequest
import com.heymoa.project.application.dto.CreateProjectTaskCommand
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

data class CreateProjectTaskRequest(
    @field:NotBlank val content: String,
    @field:Valid val assignee: AssigneeRequest? = null,
    val due: LocalDate? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.task.assigneePersonOnly}")
    fun isAssigneePerson() = assignee?.type != AssigneeType.SPEAKER_LABEL

    fun toCommand(userId: String, workspaceId: String, projectId: String) =
        CreateProjectTaskCommand(userId, workspaceId, projectId, content, assignee?.toPerson(), due)
}
