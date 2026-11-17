package com.heymoa.agentdelegation.presentation.api

import com.heymoa.agentdelegation.application.ApproveAgentOAuthConsentService
import com.heymoa.agentdelegation.application.DenyAgentOAuthConsentService
import com.heymoa.agentdelegation.application.GetAgentOAuthConsentService
import com.heymoa.agentdelegation.presentation.api.dto.AgentOAuthConsentRedirectResponse
import com.heymoa.agentdelegation.presentation.api.dto.AgentOAuthConsentResponse
import com.heymoa.agentdelegation.presentation.api.dto.ApproveAgentOAuthConsentRequest
import com.heymoa.agentdelegation.presentation.api.dto.DenyAgentOAuthConsentRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class AgentOAuthConsentController(
    private val getAgentOAuthConsentService: GetAgentOAuthConsentService,
    private val approveAgentOAuthConsentService: ApproveAgentOAuthConsentService,
    private val denyAgentOAuthConsentService: DenyAgentOAuthConsentService,
) {
    @GetMapping("/v1/agent-oauth/consent")
    fun get(
        @AuthenticationPrincipal principal: UserPrincipal,
        @RequestParam state: String,
    ): ResponseEntity<AppResponse<AgentOAuthConsentResponse>> {
        val consent = getAgentOAuthConsentService(principal.userId, state)
        return ResponseEntity.ok(AppResponse.success(AgentOAuthConsentResponse.from(consent)))
    }

    @PostMapping("/v1/agent-oauth/consent/approve")
    fun approve(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: ApproveAgentOAuthConsentRequest,
    ): ResponseEntity<AppResponse<AgentOAuthConsentRedirectResponse>> {
        val redirectUri = approveAgentOAuthConsentService(
            principal.userId,
            request.state,
            request.workspaceId,
            request.allowTaskChanges,
        )
        return ResponseEntity.ok(AppResponse.success(AgentOAuthConsentRedirectResponse(redirectUri)))
    }

    @PostMapping("/v1/agent-oauth/consent/deny")
    fun deny(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: DenyAgentOAuthConsentRequest,
    ): ResponseEntity<AppResponse<AgentOAuthConsentRedirectResponse>> {
        val redirectUri = denyAgentOAuthConsentService(principal.userId, request.state)
        return ResponseEntity.ok(AppResponse.success(AgentOAuthConsentRedirectResponse(redirectUri)))
    }
}
