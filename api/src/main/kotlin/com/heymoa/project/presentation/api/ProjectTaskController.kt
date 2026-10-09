package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.CreateProjectTaskService
import com.heymoa.project.application.GetProjectTaskRevisionsService
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.GetWorkspaceTasksService
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.application.dto.WorkspaceTaskFilter
import com.heymoa.project.presentation.api.dto.CreateProjectTaskRequest
import com.heymoa.project.presentation.api.dto.ProjectTaskListResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskRevisionListResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskRevisionResponse
import com.heymoa.project.presentation.api.dto.UpdateProjectTaskRequest
import com.heymoa.project.presentation.api.dto.WorkspaceTaskListResponse
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@RestController
class ProjectTaskController(
    private val getTasks: GetProjectTasksService,
    private val getAllTasks: GetWorkspaceTasksService,
    private val createTask: CreateProjectTaskService,
    private val updateTask: UpdateProjectTaskService,
    private val getRevisions: GetProjectTaskRevisionsService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/tasks")
    fun getWorkspaceTasks(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @RequestParam(required = false) status: KnowledgeTaskStatus?,
        @RequestParam(required = false) assigneeUserId: String?,
        @RequestParam(required = false) projectId: String?,
        @RequestParam(required = false) @Min(1) @Max(MAX_LIMIT) limit: Int?,
        @RequestParam(required = false) afterDue: LocalDate?,
        @RequestParam(required = false) afterTaskId: String?,
    ): ResponseEntity<AppResponse<WorkspaceTaskListResponse>> {
        val filter = WorkspaceTaskFilter(status, assigneeUserId, projectId)
        val page = getAllTasks(principal.userId, workspaceId, filter, limit, afterDue, afterTaskId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceTaskListResponse.from(page)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/tasks")
    fun getProjectTasks(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
    ): ResponseEntity<AppResponse<ProjectTaskListResponse>> {
        val tasks = getTasks(principal.userId, workspaceId, projectId)
        return ResponseEntity.ok(AppResponse.success(ProjectTaskListResponse(tasks.map(ProjectTaskResponse::from))))
    }

    @PostMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/tasks")
    fun createProjectTask(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @Valid @RequestBody request: CreateProjectTaskRequest,
    ): ResponseEntity<AppResponse<ProjectTaskResponse>> {
        val result = createTask(request.toCommand(principal.userId, workspaceId, projectId))
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(ProjectTaskResponse.from(result)))
    }

    @PutMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/tasks/{taskId}")
    fun updateProjectTask(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable taskId: String,
        @Valid @RequestBody request: UpdateProjectTaskRequest,
    ): ResponseEntity<AppResponse<ProjectTaskResponse>> {
        val command = request.toCommand(
            principal.userId,
            workspaceId,
            projectId,
            taskId,
        )
        return ResponseEntity.ok(AppResponse.success(ProjectTaskResponse.from(updateTask(command))))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}/tasks/{taskId}/revisions")
    fun getProjectTaskRevisions(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable taskId: String,
    ): ResponseEntity<AppResponse<ProjectTaskRevisionListResponse>> {
        val revisions = getRevisions(principal.userId, workspaceId, projectId, taskId)
        return ResponseEntity.ok(
            AppResponse.success(ProjectTaskRevisionListResponse(revisions.map(ProjectTaskRevisionResponse::from))),
        )
    }

    private companion object {
        const val MAX_LIMIT = 100L
    }
}
