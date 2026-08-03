package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.AcceptWorkspaceInvitationByTokenService
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.CancelWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceInvitationService
import com.heymoa.workspace.application.DeclineWorkspaceInvitationService
import com.heymoa.workspace.application.GetWorkspaceInvitationsService
import com.heymoa.workspace.application.dto.CreateWorkspaceInvitationCommand
import com.heymoa.workspace.presentation.api.dto.AcceptInvitationByTokenRequest
import com.heymoa.workspace.presentation.api.dto.CreateWorkspaceInvitationRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationActionResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceInvitationResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceInvitationController(
    private val createWorkspaceInvitationService: CreateWorkspaceInvitationService,
    private val getWorkspaceInvitationsService: GetWorkspaceInvitationsService,
    private val cancelWorkspaceInvitationService: CancelWorkspaceInvitationService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val acceptWorkspaceInvitationByTokenService: AcceptWorkspaceInvitationByTokenService,
    private val declineWorkspaceInvitationService: DeclineWorkspaceInvitationService,
) {
    @PostMapping("/v1/workspaces/{workspaceId}/invitations")
    fun createWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: CreateWorkspaceInvitationRequest,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = createWorkspaceInvitationService(
            CreateWorkspaceInvitationCommand(
                workspaceId = workspaceId,
                inviterUserId = principal.userId,
                email = request.email,
                role = request.role,
            ),
        )
        val body = AppResponse.success(WorkspaceInvitationActionResponse.from(result))
        return ResponseEntity.status(HttpStatus.CREATED).body(body)
    }

    @GetMapping("/v1/workspaces/{workspaceId}/invitations")
    fun getWorkspaceInvitations(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationListResponse>> {
        val invitations = getWorkspaceInvitationsService(workspaceId, principal.userId)
        val response = WorkspaceInvitationListResponse(invitations.map(WorkspaceInvitationResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/invitations/{invitationId}")
    fun cancelWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = cancelWorkspaceInvitationService(workspaceId, invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }

    @PostMapping("/v1/invitations/accept-by-token")
    fun acceptInvitationByToken(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: AcceptInvitationByTokenRequest,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = acceptWorkspaceInvitationByTokenService(request.token, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }

    @PostMapping("/v1/invitations/{invitationId}/accept")
    fun acceptWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = acceptWorkspaceInvitationService(invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }

    @PostMapping("/v1/invitations/{invitationId}/decline")
    fun declineWorkspaceInvitation(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) invitationId: String,
    ): ResponseEntity<AppResponse<WorkspaceInvitationActionResponse>> {
        val result = declineWorkspaceInvitationService(invitationId, principal.userId)
        return ResponseEntity.ok(AppResponse.success(WorkspaceInvitationActionResponse.from(result)))
    }
}
