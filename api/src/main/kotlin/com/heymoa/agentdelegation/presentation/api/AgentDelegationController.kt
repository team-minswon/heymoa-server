package com.heymoa.agentdelegation.presentation.api

import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.agentdelegation.application.GetAgentDelegationUsagesService
import com.heymoa.agentdelegation.application.GetAgentDelegationsService
import com.heymoa.agentdelegation.application.RevokeAgentDelegationService
import com.heymoa.agentdelegation.presentation.api.dto.AgentDelegationResponse
import com.heymoa.agentdelegation.presentation.api.dto.AgentDelegationUsagesResponse
import com.heymoa.agentdelegation.presentation.api.dto.AgentDelegationsResponse
import com.heymoa.agentdelegation.presentation.api.dto.CreateAgentDelegationRequest
import com.heymoa.agentdelegation.presentation.api.dto.CreatedAgentDelegationResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

/**
 * 위임은 맡긴 사람이 소유한다. 연결 화면이 내 연결을 워크스페이스와 상관없이 한 번에 보여야 해서 워크스페이스 경로
 * 아래가 아니라 `/v1/agent-delegations` 에 둔다. 만들 때의 워크스페이스는 본문에 실린다.
 */
@RestController
class AgentDelegationController(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val getAgentDelegationsService: GetAgentDelegationsService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val getAgentDelegationUsagesService: GetAgentDelegationUsagesService,
) {
    @PostMapping("/v1/agent-delegations")
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: CreateAgentDelegationRequest,
    ): ResponseEntity<AppResponse<CreatedAgentDelegationResponse>> {
        val result = createAgentDelegationService(
            principal.userId,
            request.workspaceId,
            request.name,
            request.allowTaskChanges,
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(AppResponse.success(CreatedAgentDelegationResponse.from(result)))
    }

    @GetMapping("/v1/agent-delegations")
    fun list(
        @AuthenticationPrincipal principal: UserPrincipal,
    ): ResponseEntity<AppResponse<AgentDelegationsResponse>> {
        val response = AgentDelegationsResponse(
            getAgentDelegationsService(principal.userId).map(AgentDelegationResponse::from),
        )
        return ResponseEntity.ok(AppResponse.success(response))
    }

    @DeleteMapping("/v1/agent-delegations/{delegationId}")
    fun revoke(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable delegationId: String,
    ): ResponseEntity<Void> {
        revokeAgentDelegationService(principal.userId, delegationId)
        return ResponseEntity.noContent().build()
    }

    /** 커서는 둘을 함께 보낸다. 하나만 오면 처음부터다. */
    @GetMapping("/v1/agent-delegations/{delegationId}/usages")
    fun usages(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable delegationId: String,
        @RequestParam(required = false) afterOccurredAt: Instant?,
        @RequestParam(required = false) afterUsageId: String?,
    ): ResponseEntity<AppResponse<AgentDelegationUsagesResponse>> {
        val result = getAgentDelegationUsagesService(principal.userId, delegationId, afterOccurredAt, afterUsageId)
        return ResponseEntity.ok(AppResponse.success(AgentDelegationUsagesResponse.from(result)))
    }
}
