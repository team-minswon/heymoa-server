package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.stereotype.Service

/** 동의 화면이 보일 진행 중 인가 요청(APP-886). 남의 요청은 없는 요청과 같다. */
@Service
@ConditionalOnBooleanProperty("agent-oauth.enabled")
class GetAgentOAuthConsentService(private val authorizations: AgentOAuthAuthorizations) {
    operator fun invoke(userId: String, state: String): PendingAgentOAuthConsent =
        authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
}
