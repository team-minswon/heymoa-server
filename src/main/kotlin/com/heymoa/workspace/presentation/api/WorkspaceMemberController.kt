package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.presentation.api.dto.ChangeWorkspaceMemberRoleRequest
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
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
) {
    @GetMapping("/v1/workspaces/{workspaceId}/members")
    fun getWorkspaceMembers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceMemberListResponse>> {
        val members = getWorkspaceMembersService(workspaceId, principal.userId)
        val response = WorkspaceMemberListResponse(members.map(WorkspaceMemberResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @PatchMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun changeWorkspaceMemberRole(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) userId: String,
        @RequestBody @Valid request: ChangeWorkspaceMemberRoleRequest,
    ): ResponseEntity<Unit> {
        changeWorkspaceMemberRoleService(workspaceId, principal.userId, userId, request.role)
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/members/{userId}")
    fun removeWorkspaceMember(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @PathVariable @Size(min = 13, max = 13) userId: String,
    ): ResponseEntity<Unit> {
        removeWorkspaceMemberService(workspaceId, principal.userId, userId)
        return ResponseEntity.noContent().build()
    }

    // 정적 경로라 Spring이 {userId}보다 먼저 매칭한다
    @DeleteMapping("/v1/workspaces/{workspaceId}/members/me")
    fun leaveWorkspace(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<Unit> {
        leaveWorkspaceService(workspaceId, principal.userId)
        return ResponseEntity.noContent().build()
    }
}
