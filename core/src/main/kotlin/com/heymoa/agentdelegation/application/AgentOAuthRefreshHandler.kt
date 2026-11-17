package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.shared.infra.AgentOAuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Instant

@Component
class AgentOAuthRefreshHandler(
    private val resolveHandler: ResolveAgentDelegationHandler,
    private val storageRepository: AgentOAuthStorageRepository,
    private val credentialRepository: AgentCredentialRepository,
    private val delegationRepository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val properties: AgentOAuthProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun isDelegationActive(authorizationId: String, now: Instant): Boolean =
        resolveHandler.resolveByOAuthAuthorization(authorizationId, now) != null

    fun retire(storedRefreshToken: String, authorizationId: String, expiresAt: Instant, now: Instant) {
        storageRepository.retireRefreshToken(RetiredRefreshToken(storedRefreshToken, authorizationId, now, expiresAt))
    }

    fun onStaleRefreshToken(storedRefreshToken: String, requestingClientId: String, now: Instant) {
        val retired = storageRepository.findRetiredRefreshToken(storedRefreshToken) ?: return
        val credential = credentialRepository.findByOauthAuthorizationId(retired.authorizationId)
        if (credential?.oauthRegisteredClientId != requestingClientId) {
            log.info(
                "외부 에이전트 OAuth refresh 거절: authorizationId={}, reason=client_mismatch",
                retired.authorizationId,
            )
            return
        }
        if (now.isBefore(retired.retiredAt.plus(properties.refreshReuseGrace))) {
            log.info(
                "외부 에이전트 OAuth refresh 재시도 거절: authorizationId={}, reason=within_grace",
                retired.authorizationId,
            )
            return
        }
        val delegationId = credential.delegationId
        delegationRepository.findByIdForUpdate(delegationId)?.let { delegation ->
            revocation.revoke(listOf(delegation), AgentDelegationRevokeReason.REFRESH_TOKEN_REUSED, now)
        }
        log.warn(
            "외부 에이전트 OAuth refresh 재사용 회수: delegationId={}, authorizationId={}, reason=refresh_token_reused",
            delegationId,
            retired.authorizationId,
        )
    }
}
