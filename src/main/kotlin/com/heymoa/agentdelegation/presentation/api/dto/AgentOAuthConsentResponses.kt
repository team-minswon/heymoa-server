package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.PendingAgentOAuthConsent

/** 동의 화면이 보일 것. 에이전트 이름은 에이전트가 스스로 등록한 값이라, 화면은 돌아갈 호스트와 함께 보인다. */
data class AgentOAuthConsentResponse(val clientName: String, val redirectHost: String, val scopes: List<String>) {
    companion object {
        fun from(consent: PendingAgentOAuthConsent) = AgentOAuthConsentResponse(
            clientName = consent.clientName,
            redirectHost = consent.redirectHost,
            scopes = consent.scopes.sorted(),
        )
    }
}

data class AgentOAuthConsentRedirectResponse(val redirectUri: String)
