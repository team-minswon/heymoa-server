package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.ChangeDefaultWorkspaceService
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.GetWorkspaceService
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
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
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
class WorkspaceController(
    private val createWorkspaceService: CreateWorkspaceService,
    private val getWorkspacesService: GetWorkspacesService,
    private val getWorkspaceService: GetWorkspaceService,
    private val changeDefaultWorkspaceService: ChangeDefaultWorkspaceService,
    private val updateWorkspaceService: UpdateWorkspaceService,
) {
    @PostMapping("/v1/workspaces")
    fun createWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: CreateWorkspaceRequest,
    ): ResponseEntity<AppResponse<CreateWorkspaceResponse>> {
        val command = CreateWorkspaceCommand(
            userId = principal.userId,
            name = request.name,
            description = request.description,
        )
        val result = createWorkspaceService(command)
        val response = CreateWorkspaceResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/workspaces")
    fun getWorkspaces(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<WorkspaceListResponse>> {
        val results = getWorkspacesService(principal.userId)
        val workspaces = results.map(WorkspaceResponse::from)
        val response = WorkspaceListResponse(workspaces)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @GetMapping("/v1/workspaces/{workspaceId}")
    fun getWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceResponse>> {
        val result = getWorkspaceService(principal.userId, workspaceId)
        val response = WorkspaceResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @PutMapping("/v1/users/me/default-workspace")
    fun changeDefaultWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: ChangeDefaultWorkspaceRequest,
    ): ResponseEntity<AppResponse<ChangeDefaultWorkspaceResponse>> {
        val result = changeDefaultWorkspaceService(principal.userId, request.workspaceId)
        val response = ChangeDefaultWorkspaceResponse(result.workspaceId)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }

    @PutMapping("/v1/workspaces/{workspaceId}")
    fun updateWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: UpdateWorkspaceRequest,
    ): ResponseEntity<AppResponse<UpdateWorkspaceResponse>> {
        val command = UpdateWorkspaceCommand(
            userId = principal.userId,
            workspaceId = workspaceId,
            name = request.name,
            description = request.description,
        )
        val result = updateWorkspaceService(command)
        val response = UpdateWorkspaceResponse.from(result)
        val body = AppResponse.success(response)

        return ResponseEntity.ok(body)
    }
}
