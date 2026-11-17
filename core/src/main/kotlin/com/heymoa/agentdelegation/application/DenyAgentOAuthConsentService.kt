package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DenyAgentOAuthConsentService(
    private val authorizations: AgentOAuthAuthorizations,
    private val storageRepository: AgentOAuthStorageRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, state: String): String {
        storageRepository.lockAuthorizationByState(state)
        val consent = authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
        val redirectUri = authorizations.deny(consent, userId)
        log.info("외부 에이전트 OAuth 동의 거절 완료: userId={}, clientId={}", userId, consent.clientId)
        return redirectUri
    }
}
