package com.heymoa.workspace.presentation.api

import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceMemberResponse
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class WorkspaceMemberController(private val getWorkspaceMembersService: GetWorkspaceMembersService) {
    @GetMapping("/v1/workspaces/{workspaceId}/members")
    fun getWorkspaceMembers(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceMemberListResponse>> {
        val members = getWorkspaceMembersService(workspaceId, principal.userId)
        val response = WorkspaceMemberListResponse(members.map(WorkspaceMemberResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
