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
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * web 동의 화면(APP-888)이 부르는 외부 에이전트 OAuth 동의 API(APP-886). `state` 는 server 가 동의 화면 주소에 실어 보낸
 * 값이다. 허락·거절은 에이전트로 돌아갈 주소를 돌려주고, web 이 브라우저를 그 주소로 보낸다.
 *
 * OAuth 가 꺼져 있으면 등록하지 않는다 — 경로가 없는 것과 같다.
 */
@RestController
@ConditionalOnBooleanProperty("agent-oauth.enabled")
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
        val redirectUri = approveAgentOAuthConsentService(principal.userId, request.state, request.workspaceId)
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
