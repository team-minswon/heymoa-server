package com.heymoa.agentdelegation.presentation.api

import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.agentdelegation.application.GetWorkspaceAgentDelegationsService
import com.heymoa.agentdelegation.application.RevokeWorkspaceAgentDelegationService
import com.heymoa.agentdelegation.presentation.api.dto.ChangeWorkspaceAgentAccessRequest
import com.heymoa.agentdelegation.presentation.api.dto.WorkspaceAgentDelegationResponse
import com.heymoa.agentdelegation.presentation.api.dto.WorkspaceAgentDelegationsResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 워크스페이스 ADMIN 의 외부 에이전트 관리 — 허용 켜기·끄기(APP-939), 살아 있는 연결 목록과 하나 끊기(APP-940). 맡긴 사람
 * 본인의 연결이 아니라 워크스페이스를 다루는 일이라 [AgentDelegationController] 의 `/v1/agent-delegations` 가 아니라
 * 워크스페이스 경로 아래에 둔다.
 */
@RestController
class WorkspaceAgentAccessController(
    private val changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService,
    private val getWorkspaceAgentDelegationsService: GetWorkspaceAgentDelegationsService,
    private val revokeWorkspaceAgentDelegationService: RevokeWorkspaceAgentDelegationService,
) {
    @PutMapping("/v1/workspaces/{workspaceId}/agent-access")
    fun change(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @Valid @RequestBody request: ChangeWorkspaceAgentAccessRequest,
    ): ResponseEntity<Void> {
        changeWorkspaceAgentAccessService(principal.userId, workspaceId, requireNotNull(request.allowed))
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/v1/workspaces/{workspaceId}/agent-delegations")
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
    ): ResponseEntity<AppResponse<WorkspaceAgentDelegationsResponse>> {
        val response = WorkspaceAgentDelegationsResponse(
            getWorkspaceAgentDelegationsService(
                principal.userId,
                workspaceId,
            ).map(WorkspaceAgentDelegationResponse::from),
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/workspaces/{workspaceId}/agent-delegations/{delegationId}")
    fun revoke(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable workspaceId: String,
        @PathVariable delegationId: String,
    ): ResponseEntity<Void> {
        revokeWorkspaceAgentDelegationService(principal.userId, workspaceId, delegationId)
        return ResponseEntity.noContent().build()
    }
}
