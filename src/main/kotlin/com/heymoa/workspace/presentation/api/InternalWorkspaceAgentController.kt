package com.heymoa.workspace.presentation.api

import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.presentation.api.AgentApi
import com.heymoa.agentchat.presentation.api.AgentRead
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.workspace.application.GetWorkspaceGuestsService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.presentation.api.dto.InternalWorkspaceMemberListResponse
import com.heymoa.workspace.presentation.api.dto.InternalWorkspaceMemberResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceGuestListResponse
import com.heymoa.workspace.presentation.api.dto.WorkspaceGuestResponse
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 앱 안 에이전트가 사용자 이름으로 읽는 워크스페이스 사람들. 공개 경로를 거울로 옮겼다. */
@AgentApi
@RestController
class InternalWorkspaceAgentController(
    private val getWorkspaceMembersService: GetWorkspaceMembersService,
    private val getWorkspaceGuestsService: GetWorkspaceGuestsService,
) {
    @AgentRead(scope = AgentScopeTarget.NONE)
    @GetMapping("/internal/v1/workspaces/{workspaceId}/members")
    fun getWorkspaceMembers(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<InternalWorkspaceMemberListResponse>> {
        val members = getWorkspaceMembersService(workspaceId, requestedBy)
        val response = InternalWorkspaceMemberListResponse(members.map(InternalWorkspaceMemberResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @AgentRead(scope = AgentScopeTarget.NONE)
    @GetMapping("/internal/v1/workspaces/{workspaceId}/guests")
    fun getWorkspaceGuests(
        @PathVariable workspaceId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<WorkspaceGuestListResponse>> {
        val guests = getWorkspaceGuestsService(workspaceId, requestedBy)
        val response = WorkspaceGuestListResponse(guests.map(WorkspaceGuestResponse::from))
        return ResponseEntity.ok(AppResponse.success(response))
    }
}
