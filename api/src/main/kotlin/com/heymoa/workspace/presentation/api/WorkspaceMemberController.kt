package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.RenameWorkspaceMemberService
import com.heymoa.workspace.presentation.api.dto.ChangeWorkspaceMemberRoleRequest
import com.heymoa.workspace.presentation.api.dto.RenameWorkspaceMemberRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceNameConfirmationRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceMemberController(
    private val getWorkspaceMembersService: GetWorkspaceMembersService,
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val renameWorkspaceMemberService: RenameWorkspaceMemberService,
) {
    @GetMapping("/v1/workspaces/{workspaceId}/members")
    fun getWorkspaceMembers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceMemberListResponse>> {
        val members = getWorkspaceMembersService(workspaceId, principal.userId)
        val response = WorkspaceMemberListResponse(members.map(WorkspaceMemberResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PatchMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun changeWorkspaceMemberRole(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable userId: String,
        @RequestBody @Valid request: ChangeWorkspaceMemberRoleRequest,
    ): ResponseEntity<Unit> {
        changeWorkspaceMemberRoleService(workspaceId, principal.userId, userId, request.role)
        return ResponseEntity.noContent().build()
    }

    @PatchMapping("/v1/workspaces/{workspaceId}/members/{userId}/display-name")
    fun renameWorkspaceMember(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable userId: String,
        @Valid @RequestBody request: RenameWorkspaceMemberRequest,
    ): ResponseEntity<AppResponse<WorkspaceMemberResponse>> {
        val result = renameWorkspaceMemberService(workspaceId, principal.userId, userId, request.displayName)
        return ResponseEntity.ok(AppResponse.success(WorkspaceMemberResponse.from(result)))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun removeWorkspaceMember(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable userId: String,
    ): ResponseEntity<Unit> {
        removeWorkspaceMemberService(workspaceId, principal.userId, userId)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/members/me")
    fun leaveWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: WorkspaceNameConfirmationRequest,
    ): ResponseEntity<Unit> {
        leaveWorkspaceService(workspaceId, principal.userId, requireNotNull(request.workspaceName))
        return ResponseEntity.noContent().build()
    }
}
