package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.presentation.api.dto.AgentBatchWriteResponse
import com.heymoa.agentchat.presentation.api.dto.AgentCreateProjectTasksRequest
import com.heymoa.agentchat.presentation.api.dto.AgentPatchProjectTasksRequest
import com.heymoa.agentchat.presentation.api.dto.AgentWriteResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.project.application.CreateProjectTaskService
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.GetAgentTasksService.AssigneeQuery
import com.heymoa.project.application.GetProjectMeetingLinksService
import com.heymoa.project.application.GetProjectService
import com.heymoa.project.application.GetProjectTaskRevisionsService
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.GetProjectsService
import com.heymoa.project.application.GetWorkspaceTasksService
import com.heymoa.project.application.PatchProjectTaskHandler
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.project.presentation.api.dto.CreateProjectTaskRequest
import com.heymoa.project.presentation.api.dto.PatchProjectTaskRequest
import com.heymoa.project.presentation.api.dto.ProjectListResponse
import com.heymoa.project.presentation.api.dto.ProjectMeetingLinksResponse
import com.heymoa.project.presentation.api.dto.ProjectResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskListResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskRevisionListResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskRevisionResponse
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.validation.Valid
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@AgentApi
@RestController
class InternalProjectAgentController(
    private val getProjectsService: GetProjectsService,
    private val getProjectService: GetProjectService,
    private val getMeetingLinks: GetProjectMeetingLinksService,
    private val getAllTasks: GetWorkspaceTasksService,
    private val getTasks: GetProjectTasksService,
    private val getRevisions: GetProjectTaskRevisionsService,
    private val searchTasks: GetAgentTasksService,
    private val createTask: CreateProjectTaskService,
    private val patchTask: PatchProjectTaskHandler,
    private val runner: AgentWriteRunner,
    private val scopeHandler: AgentScopeHandler,
) {
    @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/projects")
    fun getProjects(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectListResponse>> {
        val visible = scopeHandler.visibleProjects(turnId)
        val projects = getProjectsService(requestedBy, workspaceId).within(visible) { it.projectId }
        return ResponseEntity.ok(AppResponse.success(ProjectListResponse(projects.map(ProjectResponse::from))))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun getProject(
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val project = getProjectService(requestedBy, workspaceId, projectId)
        return ResponseEntity.ok(AppResponse.success(ProjectResponse.from(project)))
    }

    @AgentRead(scope = AgentScopeTarget.PROJECT, scopeVariable = "projectId")
    @GetMapping("/internal/v1/projects/{projectId}/meeting-links")
    fun getMeetingLinks(
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
        @RequestParam(required = false) noteId: String?,
    ): ResponseEntity<AppResponse<ProjectMeetingLinksResponse>> {
        val links = getMeetingLinks(requestedBy, projectId, noteId)
        return ResponseEntity.ok(AppResponse.success(ProjectMeetingLinksResponse.from(links)))
    }

    @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/tasks")
    fun getWorkspaceTasks(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectTaskListResponse>> {
        val visible = scopeHandler.visibleProjects(turnId)
        val tasks = getAllTasks(requestedBy, workspaceId).tasks.within(visible) { it.projectId }
        return ResponseEntity.ok(AppResponse.success(ProjectTaskListResponse(tasks.map(ProjectTaskResponse::from))))
    }

    @AgentRead(scope = AgentScopeTarget.WORKSPACE, scopeVariable = "workspaceId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/tasks/search")
    fun searchWorkspaceTasks(
        @PathVariable workspaceId: String,
        @RequestParam(required = false) projectId: String?,
        @RequestParam(required = false) status: KnowledgeTaskStatus?,
        @RequestParam(required = false) assignee: String?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) dueBefore: LocalDate?,
        @RequestParam(defaultValue = "false") dueMissing: Boolean,
        @RequestParam(defaultValue = "false") overdue: Boolean,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectTaskListResponse>> {
        val assigneeQuery = assigneeQueryOf(assignee)
        val query = GetAgentTasksService.Query(projectId, status, assigneeQuery, dueBefore, dueMissing, overdue)
        val visible = scopeHandler.visibleProjects(turnId)
        val tasks = searchTasks(requestedBy, workspaceId, query).tasks.within(visible) { it.projectId }
        return ResponseEntity.ok(AppResponse.success(ProjectTaskListResponse(tasks.map(ProjectTaskResponse::from))))
    }

    @AgentRead(scope = AgentScopeTarget.TASK, scopeVariable = "projectId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks")
    fun getProjectTasks(
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectTaskListResponse>> {
        val tasks = getTasks(requestedBy, workspaceId, projectId)
        return ResponseEntity.ok(AppResponse.success(ProjectTaskListResponse(tasks.map(ProjectTaskResponse::from))))
    }

    @AgentRead(scope = AgentScopeTarget.TASK, scopeVariable = "projectId")
    @GetMapping("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks/{taskId}/revisions")
    fun getProjectTaskRevisions(
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable taskId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<ProjectTaskRevisionListResponse>> {
        val revisions = getRevisions(requestedBy, workspaceId, projectId, taskId)
        return ResponseEntity.ok(
            AppResponse.success(ProjectTaskRevisionListResponse(revisions.map(ProjectTaskRevisionResponse::from))),
        )
    }

    @ApprovedAgentWrite(AgentWriteOperation.TASK_CREATE, scope = AgentScopeTarget.TASK, scopeVariable = "projectId")
    @PostMapping("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks")
    fun createProjectTask(
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: CreateProjectTaskRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<ProjectTaskResponse>>> {
        val response = create(requestedBy, workspaceId, projectId, request)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.TASK_UPDATE, scope = AgentScopeTarget.TASK, scopeVariable = "projectId")
    @PutMapping("/internal/v1/workspaces/{workspaceId}/projects/{projectId}/tasks/{taskId}")
    fun updateProjectTask(
        @PathVariable workspaceId: String,
        @PathVariable projectId: String,
        @PathVariable taskId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: PatchProjectTaskRequest,
    ): ResponseEntity<AppResponse<AgentWriteResponse<ProjectTaskResponse>>> {
        val response = patch(requestedBy, workspaceId, projectId, taskId, request)
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.TASKS_BATCH_CREATE, scope = AgentScopeTarget.TASK, perItem = true)
    @PostMapping("/internal/v1/workspaces/{workspaceId}/tasks/batch")
    fun createProjectTasks(
        @PathVariable workspaceId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: AgentCreateProjectTasksRequest,
    ): ResponseEntity<AppResponse<AgentBatchWriteResponse>> {
        val response = runner.each(request.items, { it.projectId }) {
            val result = create(requestedBy, workspaceId, it.projectId, it.task)
            ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(result))
        }
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @ApprovedAgentWrite(AgentWriteOperation.TASKS_BATCH_UPDATE, scope = AgentScopeTarget.TASK, perItem = true)
    @PatchMapping("/internal/v1/workspaces/{workspaceId}/tasks/batch")
    fun updateProjectTasks(
        @PathVariable workspaceId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
        @Valid @RequestBody request: AgentPatchProjectTasksRequest,
    ): ResponseEntity<AppResponse<AgentBatchWriteResponse>> {
        val response = runner.each(request.items, { it.projectId }) {
            val result = patch(requestedBy, workspaceId, it.projectId, it.taskId, it.changes)
            ResponseEntity.ok(AppResponse.success(result))
        }
        return ResponseEntity.ok(AppResponse.success(response))
    }

    private fun create(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        request: CreateProjectTaskRequest,
    ): AgentWriteResponse<ProjectTaskResponse> {
        val command = request.toCommand(requestedBy, workspaceId, projectId)
        val result = createTask(command.copy(changeSource = ProjectTaskChangeSource.AGENT_CHAT))
        return AgentWriteResponse.of(ProjectTaskResponse.from(result), AgentWriteTargetKind.TASK, result.taskId)
    }

    private fun patch(
        requestedBy: String,
        workspaceId: String,
        projectId: String,
        taskId: String,
        request: PatchProjectTaskRequest,
    ): AgentWriteResponse<ProjectTaskResponse> {
        val patched = patchTask(request.toCommand(requestedBy, workspaceId, projectId, taskId))
        return AgentWriteResponse.patched(
            ProjectTaskResponse.from(patched.result),
            AgentWriteTargetKind.TASK,
            taskId,
            patched.overwritten,
        )
    }

    private fun assigneeQueryOf(raw: String?): AssigneeQuery? = when (raw) {
        null -> null
        ASSIGNEE_NONE -> AssigneeQuery.Unassigned
        ASSIGNEE_ME -> AssigneeQuery.Me
        else -> AssigneeQuery.User(raw)
    }

    private fun <T> List<T>.within(visible: Set<String>?, projectIdOf: (T) -> String): List<T> =
        if (visible == null) this else filter { projectIdOf(it) in visible }

    private companion object {
        const val ASSIGNEE_NONE = "none"
        const val ASSIGNEE_ME = "me"
    }
}
