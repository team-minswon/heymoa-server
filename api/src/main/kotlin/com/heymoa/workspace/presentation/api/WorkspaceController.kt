package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.ReauthProofCookies
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.GetWorkspaceService
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceResponse
import com.heymoa.workspace.presentation.api.dto.UpdateWorkspaceRequest
import com.heymoa.workspace.presentation.api.dto.UpdateWorkspaceResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceNameConfirmationRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceResponse
import jakarta.validation.Valid
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.DeleteMapping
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
    private val updateWorkspaceService: UpdateWorkspaceService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val reauthProofCookies: ReauthProofCookies,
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
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(CreateWorkspaceResponse.from(result)))
    }

    @GetMapping("/v1/workspaces")
    fun getWorkspaces(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<WorkspaceListResponse>> {
        val results = getWorkspacesService(principal.userId)
        val workspaces = results.map(WorkspaceResponse::from)
        return ResponseEntity.ok(AppResponse.success(WorkspaceListResponse(workspaces)))
    }

    @GetMapping("/v1/workspaces/{workspaceId}")
    fun getWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceResponse>> {
        val result = getWorkspaceService(principal.userId, workspaceId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceResponse.from(result)))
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
        return ResponseEntity.ok(AppResponse.success(UpdateWorkspaceResponse.from(result)))
    }

    /**
     * 관리자만(PRO-69, APP-1380). 본문의 이름과 쿠키의 재로그인 증명이 맞으면 모든 멤버의 접근이 즉시 막히고 실제 삭제는 비동기다.
     * 녹음 중이면 409. 증명 쿠키는 성공하면 지운다(한 번만 쓴다).
     */
    @DeleteMapping("/v1/workspaces/{workspaceId}")
    fun deleteWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: WorkspaceNameConfirmationRequest,
        @CookieValue(ReauthProofCookies.NAME, required = false) reauthProof: String?,
    ): ResponseEntity<AppResponse<Unit>> {
        deleteWorkspaceService(principal.userId, workspaceId, requireNotNull(request.workspaceName), reauthProof)
        return ResponseEntity.noContent()
            .header(HttpHeaders.SET_COOKIE, reauthProofCookies.expire().toString())
            .build()
    }
}
