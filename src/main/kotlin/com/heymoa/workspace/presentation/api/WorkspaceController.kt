package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.openapi.OpenApiConfig
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.ChangeDefaultWorkspaceService
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.presentation.api.dto.ChangeDefaultWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.ChangeDefaultWorkspaceResponse
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceResponse
import com.heymoa.workspace.presentation.api.dto.UpdateWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.UpdateWorkspaceResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
@Tag(name = "Workspace", description = "워크스페이스 API")
class WorkspaceController(
    private val createWorkspaceService: CreateWorkspaceService,
    private val getWorkspacesService: GetWorkspacesService,
    private val changeDefaultWorkspaceService: ChangeDefaultWorkspaceService,
    private val updateWorkspaceService: UpdateWorkspaceService,
) {
    @PostMapping("/v1/workspaces")
    @Operation(summary = "워크스페이스 생성")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "201", description = "워크스페이스 생성 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "잘못된 이름 또는 설명"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun createWorkspace(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: CreateWorkspaceRequest,
    ): ResponseEntity<AppResponse<CreateWorkspaceResponse>> {
        val result =
            createWorkspaceService(
                CreateWorkspaceCommand(
                    userId = principal.userId,
                    name = request.name,
                    description = request.description,
                ),
            )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AppResponse.success(CreateWorkspaceResponse.from(result)))
    }

    @GetMapping("/v1/workspaces")
    @Operation(summary = "워크스페이스 목록 조회")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "워크스페이스 목록 조회 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun getWorkspaces(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<WorkspaceListResponse>> {
        val workspaces = getWorkspacesService(principal.userId).map(WorkspaceResponse::from)
        return ResponseEntity.ok(AppResponse.success(WorkspaceListResponse(workspaces)))
    }

    @PutMapping("/v1/users/me/default-workspace")
    @Operation(summary = "기본 워크스페이스 변경")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "기본 워크스페이스 변경 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "잘못된 요청"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "404", description = "참여 워크스페이스를 찾을 수 없음"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun changeDefaultWorkspace(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: ChangeDefaultWorkspaceRequest,
    ): ResponseEntity<AppResponse<ChangeDefaultWorkspaceResponse>> {
        val result = changeDefaultWorkspaceService(principal.userId, request.workspaceId)
        return ResponseEntity.ok(AppResponse.success(ChangeDefaultWorkspaceResponse(result.workspaceId)))
    }

    @PutMapping("/v1/workspaces/{workspaceId}")
    @Operation(summary = "워크스페이스 정보 변경")
    @SecurityRequirement(name = OpenApiConfig.ACCESS_COOKIE_SCHEME)
    @ApiResponses(
        value = [
            ApiResponse(responseCode = "200", description = "워크스페이스 정보 변경 성공", useReturnTypeSchema = true),
            ApiResponse(responseCode = "400", description = "잘못된 이름 또는 설명"),
            ApiResponse(responseCode = "401", description = "인증 필요"),
            ApiResponse(responseCode = "403", description = "ADMIN 권한 없음"),
            ApiResponse(responseCode = "404", description = "참여 워크스페이스를 찾을 수 없음"),
            ApiResponse(responseCode = "500", description = "서버 내부 오류"),
        ],
    )
    fun updateWorkspace(
        @Parameter(hidden = true)
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: UpdateWorkspaceRequest,
    ): ResponseEntity<AppResponse<UpdateWorkspaceResponse>> {
        val result = updateWorkspaceService(
            UpdateWorkspaceCommand(
                userId = principal.userId,
                workspaceId = workspaceId,
                name = request.name,
                description = request.description,
            ),
        )
        return ResponseEntity.ok(AppResponse.success(UpdateWorkspaceResponse.from(result)))
    }
}
