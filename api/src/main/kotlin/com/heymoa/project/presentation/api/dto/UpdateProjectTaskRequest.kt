package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.presentation.api.dto.AssigneeRequest
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.time.LocalDate

data class UpdateProjectTaskRequest(
    @field:NotNull @field:Min(1) val revision: Long? = null,
    @field:NotBlank val content: String,
    @field:NotNull val taskStatus: KnowledgeTaskStatus? = null,
    @field:Valid val assignee: TaskAssigneeRequest? = null,
    val due: LocalDate? = null,
) {
    fun toCommand(userId: String, workspaceId: String, projectId: String, taskId: String) = UpdateProjectTaskCommand(
        userId,
        workspaceId,
        projectId,
        taskId,
        requireNotNull(revision),
        content,
        requireNotNull(taskStatus),
        assignee?.toAssignee(),
        due,
    )

    /** 사람은 `{type, id}`, 유지하는 회의 라벨은 읽은 `{type: SPEAKER_LABEL, noteId, label}` 그대로입니다. */
    data class TaskAssigneeRequest(
        val type: AssigneeType,
        val id: String? = null,
        val noteId: String? = null,
        val label: String? = null,
    ) {
        @JsonIgnore
        @AssertTrue(message = "{heymoa.task.assigneeIdOrNoteLabel}")
        fun isShapeValid() = when (type) {
            AssigneeType.SPEAKER_LABEL ->
                noteId != null && AssigneeRequest(type, id, label).isShapeValid()

            else -> AssigneeRequest(type, id, label).isShapeValid() && noteId == null
        }

        fun toAssignee(): Assignee = when (type) {
            AssigneeType.SPEAKER_LABEL -> Assignee.speaker(requireNotNull(noteId), requireNotNull(label))
            else -> AssigneeRequest(type, id).toPerson()
        }
    }
}
