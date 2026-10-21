package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.project.application.dto.PatchProjectTaskCommand
import com.heymoa.project.presentation.api.dto.UpdateProjectTaskRequest.TaskAssigneeRequest
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.NotBlank
import java.time.LocalDate

/**
 * 에이전트의 할 일 수정입니다. 판을 싣지 않고 승인 카드가 바꾼 필드만, 카드에 보인 바뀌기 전 값(`before`)과 함께 보냅니다.
 * 빠진 필드는 지금 값을 그대로 둡니다. 담당·기한은 `value: null` 이 해제입니다. 값 검증은 [UpdateProjectTaskRequest] 와 같습니다.
 */
data class PatchProjectTaskRequest(
    @field:Valid val content: Content? = null,
    val taskStatus: TaskStatus? = null,
    @field:Valid val assignee: Assignee? = null,
    val due: Due? = null,
) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.patch.empty}")
    fun isAnyFieldPresent() = listOfNotNull(content, taskStatus, assignee, due).isNotEmpty()

    fun toCommand(userId: String, workspaceId: String, projectId: String, taskId: String) = PatchProjectTaskCommand(
        userId,
        workspaceId,
        projectId,
        taskId,
        content?.let { FieldPatch(::content.name, it.value, it.before) },
        taskStatus?.let { FieldPatch(::taskStatus.name, it.value, it.before) },
        assignee?.let { FieldPatch(::assignee.name, it.value?.toAssignee(), it.before?.toAssignee()) },
        due?.let { FieldPatch(::due.name, it.value, it.before) },
    )

    data class Content(@field:NotBlank val value: String, val before: String)

    data class TaskStatus(val value: KnowledgeTaskStatus, val before: KnowledgeTaskStatus)

    /** 담당이 없던 카드면 `before` 가 null 입니다. 둘 다 생략할 수 없습니다 — 생략과 해제가 갈리지 않습니다. */
    data class Assignee(
        @field:Valid @param:JsonProperty(required = true) val value: TaskAssigneeRequest?,
        @field:Valid @param:JsonProperty(required = true) val before: TaskAssigneeRequest?,
    )

    data class Due(
        @param:JsonProperty(required = true) val value: LocalDate?,
        @param:JsonProperty(required = true) val before: LocalDate?,
    )
}
