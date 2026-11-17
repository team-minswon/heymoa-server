package com.heymoa.agentdelegation.presentation.api.dto

import com.heymoa.agentdelegation.application.PendingAgentOAuthConsent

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
