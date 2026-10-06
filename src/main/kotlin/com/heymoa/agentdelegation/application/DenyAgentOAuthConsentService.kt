package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트의 인가 요청을 거절한다(APP-886). 아무것도 만들지 않고, 진행 중 인가 기록은 SAS 가 지운다. 같은 요청의
 * 허락과 같은 잠금을 잡고 다시 읽는다([ApproveAgentOAuthConsentService]).
 */
@Service
@ConditionalOnBooleanProperty("agent-oauth.enabled")
class DenyAgentOAuthConsentService(
    private val authorizations: AgentOAuthAuthorizations,
    private val storageRepository: AgentOAuthStorageRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** @return 에이전트로 돌아갈 주소(`error=access_denied` 와 에이전트의 state 를 실었다) */
    @Transactional
    operator fun invoke(userId: String, state: String): String {
        storageRepository.lockAuthorizationByState(state)
        val consent = authorizations.findPendingConsent(state, userId) ?: throw AgentOAuthRequestNotFoundException()
        val redirectUri = authorizations.deny(consent, userId)
        log.info("외부 에이전트 OAuth 동의 거절 완료: userId={}, clientId={}", userId, consent.clientId)
        return redirectUri
    }
}
