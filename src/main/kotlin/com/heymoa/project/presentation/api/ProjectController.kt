package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.project.application.CreateProjectService
import com.heymoa.project.application.DeleteProjectService
import com.heymoa.project.application.GetProjectService
import com.heymoa.project.application.GetProjectsService
import com.heymoa.project.application.UpdateProjectService
import com.heymoa.project.application.dto.CreateProjectCommand
import com.heymoa.project.application.dto.UpdateProjectCommand
import com.heymoa.project.presentation.api.dto.ProjectListResponse
import com.heymoa.project.presentation.api.dto.ProjectRequest
import com.heymoa.project.presentation.api.dto.ProjectResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class ProjectController(
    private val createProjectService: CreateProjectService,
    private val getProjectsService: GetProjectsService,
    private val getProjectService: GetProjectService,
    private val updateProjectService: UpdateProjectService,
    private val deleteProjectService: DeleteProjectService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/projects")
    fun createProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val command = CreateProjectCommand(principal.userId, workspaceId, request.name, request.description)
        val result = createProjectService(command)
        val response = ProjectResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects")
    fun getProjects(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<ProjectListResponse>> {
        val results = getProjectsService(principal.userId, workspaceId)
        val projects = results.map(ProjectResponse::from)
        val response = ProjectListResponse(projects)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun getProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val result = getProjectService(principal.userId, workspaceId, projectId)
        val response = ProjectResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @PutMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun updateProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val command = UpdateProjectCommand(
            principal.userId,
            workspaceId,
            projectId,
            request.name,
            request.description,
        )
        val result = updateProjectService(command)
        val response = ProjectResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    fun deleteProject(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<Void> {
        deleteProjectService(principal.userId, workspaceId, projectId)
        return ResponseEntity.noContent().build()
    }
}
