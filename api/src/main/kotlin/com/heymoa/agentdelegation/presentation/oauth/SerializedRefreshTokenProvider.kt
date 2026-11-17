package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthRefreshHandler
import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import org.springframework.security.authentication.AuthenticationProvider
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2ErrorCodes
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2RefreshTokenAuthenticationToken
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

/** SAS 는 refresh 를 잠그지 않아 같은 refresh 가 동시에 오면 둘 다 새 토큰을 만듭니다. 행을 잠그고, 거절도 커밋한 뒤 다시 던집니다. */
class SerializedRefreshTokenProvider(
    private val delegate: AuthenticationProvider,
    private val store: DigestOAuth2AuthorizationStore,
    private val storageRepository: AgentOAuthStorageRepository,
    private val refreshHandler: AgentOAuthRefreshHandler,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) : AuthenticationProvider {
    override fun supports(authentication: Class<*>): Boolean = delegate.supports(authentication)

    override fun authenticate(authentication: Authentication): Authentication? {
        val refresh = authentication as OAuth2RefreshTokenAuthenticationToken
        val clientId = authenticatedClientId(refresh)
        val stored = store.digestOf(refresh.refreshToken)
        var rejected: OAuth2AuthenticationException? = null
        val result = transactionTemplate.execute {
            try {
                refresh(authentication, stored, clientId)
            } catch (e: OAuth2AuthenticationException) {
                rejected = e
                null
            }
        }
        rejected?.let { throw it }
        return result
    }

    private fun refresh(authentication: Authentication, stored: String, clientId: String): Authentication? {
        val authorizationId = storageRepository.lockAuthorizationByRefreshToken(stored)
        val now = clock.instant()
        if (authorizationId == null) {
            refreshHandler.onStaleRefreshToken(stored, clientId, now)
            throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT)
        }
        if (!refreshHandler.isDelegationActive(authorizationId, now)) {
            throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT)
        }
        val expiresAt = store.findById(authorizationId)?.refreshToken?.token?.expiresAt
            ?: throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT)
        val refreshed = delegate.authenticate(authentication)
        refreshHandler.retire(stored, authorizationId, expiresAt, clock.instant())
        return refreshed
    }

    private fun authenticatedClientId(refresh: OAuth2RefreshTokenAuthenticationToken): String {
        val client = (refresh.principal as? OAuth2ClientAuthenticationToken)
            ?.takeIf { it.isAuthenticated }
            ?.registeredClient
            ?: throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT)
        return client.id
    }
}
