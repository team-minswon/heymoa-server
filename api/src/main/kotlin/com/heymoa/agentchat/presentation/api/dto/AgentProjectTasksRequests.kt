package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.project.presentation.api.dto.CreateProjectTaskRequest
import com.heymoa.project.presentation.api.dto.PatchProjectTaskRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue

/**
 * 에이전트의 할 일 일괄 생성입니다. 항목마다 프로젝트와 공개 경로와 같은 생성 요청을 보냅니다. 할 일은 여러 프로젝트에
 * 걸칠 수 있고, 항목마다 따로 반영합니다.
 */
data class AgentCreateProjectTasksRequest(@field:AgentBatchItems val items: List<@Valid Item>) {
    data class Item(val projectId: String, @field:Valid val task: CreateProjectTaskRequest)
}

/**
 * 에이전트의 할 일 일괄 수정입니다. 항목마다 할 일과 [PatchProjectTaskRequest] 와 같은 모양으로 바꾼 필드와 바뀌기 전 값을
 * 보냅니다. 항목마다 따로 반영합니다. 한 할 일은 한 번만 옵니다 — 두 번 오면 뒤의 `before` 가 앞 항목이 바꾼 값과
 * 비교돼 `overwritten` 이 틀어집니다.
 */
data class AgentPatchProjectTasksRequest(@field:AgentBatchItems val items: List<@Valid Item>) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.task.duplicate}")
    fun isTargetsUnique() = items.map { it.projectId to it.taskId }.toSet().size == items.size

    data class Item(val projectId: String, val taskId: String, @field:Valid val changes: PatchProjectTaskRequest)
}
