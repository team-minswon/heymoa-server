package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import org.springframework.stereotype.Service

@Service
class GetAgentOAuthConsentService(private val authorizations: AgentOAuthAuthorizations) {
    operator fun invoke(userId: String, state: String): PendingAgentOAuthConsent =
        authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
}
