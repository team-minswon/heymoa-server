package com.heymoa.agentchat.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.project.presentation.api.dto.CreateProjectTaskRequest
import com.heymoa.project.presentation.api.dto.PatchProjectTaskRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue

data class AgentCreateProjectTasksRequest(@field:AgentBatchItems val items: List<@Valid Item>) {
    data class Item(val projectId: String, @field:Valid val task: CreateProjectTaskRequest)
}

data class AgentPatchProjectTasksRequest(@field:AgentBatchItems val items: List<@Valid Item>) {
    @JsonIgnore
    @AssertTrue(message = "{heymoa.task.duplicate}")
    fun isTargetsUnique() = items.map { it.projectId to it.taskId }.toSet().size == items.size

    data class Item(val projectId: String, val taskId: String, @field:Valid val changes: PatchProjectTaskRequest)
}
