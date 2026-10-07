package com.heymoa.agentdelegation.presentation.api

import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.agentdelegation.presentation.api.dto.ChangeWorkspaceAgentAccessRequest
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 워크스페이스 ADMIN 의 외부 에이전트 관리(APP-939). 위임 하나가 아니라 워크스페이스의 설정이라 [AgentDelegationController] 의
 * `/v1/agent-delegations` 가 아니라 워크스페이스 경로 아래에 둔다.
 */
@RestController
class WorkspaceAgentAccessController(
    private val changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService,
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
}
