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

/**
 * 앱 안 에이전트가 사용자 이름으로 읽는 프로젝트와, 읽고 쓰는 할 일입니다. 공개 경로를 거울로 옮겼습니다.
 * 할 일 이력에는 변경 경로 `AGENT_CHAT` 이 남습니다. 수정은 판 대신 바뀌기 전 값을 받아 바꾼 필드만 덮어씁니다.
 * 일괄 생성·수정은 승인 카드 한 장으로 항목마다 따로 반영합니다.
 *
 * 턴에 카드를 붙였으면 할 일 경로는 그 할 일이 속한 프로젝트로 범위를 봅니다 — 할 일 서비스가 (프로젝트, 할 일) 짝으로 찾으므로
 * 경로의 프로젝트가 곧 할 일의 프로젝트입니다. 워크스페이스 단위 목록·검색은 막지 않고 범위 안 프로젝트로 결과를 좁힙니다.
 */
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

    /** 공개 경로(`/v1/projects/{projectId}/meeting-links`)와 같은 모양입니다. [noteId] 를 주면 그 노트 둘레만 남깁니다. */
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

    /** 쪽을 나누지 않고 전건을 읽습니다. 응답은 `tasks` 하나입니다. */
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

    /** 조건은 모두 선택이고 AND 로 합칩니다. `assignee` 는 `none`·`me`·계정 ID 입니다. */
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

    /** 항목마다 따로 만듭니다. 한 항목이 권한·상태로 거절돼도 나머지는 만들어지고, 같은 승인으로 다시 와도 끝난 항목은 다시 안 만듭니다. */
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

    /** 항목마다 따로 바꾼 필드만 덮습니다. 한 항목이 권한·상태·삭제로 거절돼도 나머지는 반영됩니다. */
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

    /** 질의의 담당 어휘(`none`·`me`·계정 ID)를 풉니다. */
    private fun assigneeQueryOf(raw: String?): AssigneeQuery? = when (raw) {
        null -> null
        ASSIGNEE_NONE -> AssigneeQuery.Unassigned
        ASSIGNEE_ME -> AssigneeQuery.Me
        else -> AssigneeQuery.User(raw)
    }

    /** 카드 범위 안 프로젝트의 것만 남깁니다. [visible] 이 `null` 이면(카드 없음) 그대로입니다. */
    private fun <T> List<T>.within(visible: Set<String>?, projectIdOf: (T) -> String): List<T> =
        if (visible == null) this else filter { projectIdOf(it) in visible }

    private companion object {
        const val ASSIGNEE_NONE = "none"
        const val ASSIGNEE_ME = "me"
    }
}
