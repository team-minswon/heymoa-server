package com.heymoa.project.presentation.api

import com.heymoa.common.presentation.api.openapi.OpenApiConfig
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
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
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
@Tag(name = "Project", description = "프로젝트 API")
class ProjectController(
    private val createProjectService: CreateProjectService,
    private val getProjectsService: GetProjectsService,
    private val getProjectService: GetProjectService,
    private val updateProjectService: UpdateProjectService,
    private val deleteProjectService: DeleteProjectService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/projects")
    @Operation(summary = "프로젝트 생성")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "프로젝트 생성 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "잘못된 요청"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "404", description = "워크스페이스를 찾을 수 없음"),
        ],
    )
    fun createProject(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val result = createProjectService(
            CreateProjectCommand(principal.userId, workspaceId, request.name, request.description),
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(ProjectResponse.from(result)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects")
    @Operation(summary = "프로젝트 목록 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "프로젝트 목록 조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "404", description = "워크스페이스를 찾을 수 없음"),
        ],
    )
    fun getProjects(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<ProjectListResponse>> {
        val projects = getProjectsService(principal.userId, workspaceId).map(ProjectResponse::from)
        return ResponseEntity.ok(AppResponse.success(ProjectListResponse(projects)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    @Operation(summary = "프로젝트 상세 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "프로젝트 상세 조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
        ],
    )
    fun getProject(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<AppResponse<ProjectResponse>> = ResponseEntity.ok(
        AppResponse.success(ProjectResponse.from(getProjectService(principal.userId, workspaceId, projectId))),
    )

    @PutMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    @Operation(summary = "프로젝트 정보 변경")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "프로젝트 정보 변경 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "잘못된 요청"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
        ],
    )
    fun updateProject(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
        @Valid @RequestBody request: ProjectRequest,
    ): ResponseEntity<AppResponse<ProjectResponse>> {
        val result = updateProjectService(
            UpdateProjectCommand(
                principal.userId,
                workspaceId,
                projectId,
                request.name,
                request.description,
            ),
        )
        return ResponseEntity.ok(AppResponse.success(ProjectResponse.from(result)))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/projects/{projectId}")
    @Operation(summary = "프로젝트 삭제")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "204", description = "프로젝트 삭제 성공"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "403", description = "ADMIN 권한 없음"),
            ApiResponse(responseCode = "404", description = "워크스페이스 또는 프로젝트를 찾을 수 없음"),
        ],
    )
    fun deleteProject(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) projectId: String,
    ): ResponseEntity<Void> {
        deleteProjectService(principal.userId, workspaceId, projectId)
        return ResponseEntity.noContent().build()
    }
}
