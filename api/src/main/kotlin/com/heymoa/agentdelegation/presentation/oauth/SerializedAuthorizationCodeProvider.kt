package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import org.springframework.security.authentication.AuthenticationProvider
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken
import org.springframework.transaction.support.TransactionTemplate

/**
 * SAS 는 코드를 잠그지 않고 읽어 판단해, 같은 코드가 동시에 두 번 오면 둘 다 토큰을 받습니다. 행을 먼저 잠급니다.
 * 재사용이면 SAS 가 앞 토큰을 무효로 저장한 뒤 `invalid_grant` 를 던지므로, 롤백하지 않고 커밋한 뒤 다시 던집니다.
 */
class SerializedAuthorizationCodeProvider(
    private val delegate: AuthenticationProvider,
    private val store: DigestOAuth2AuthorizationStore,
    private val storageRepository: AgentOAuthStorageRepository,
    private val transactionTemplate: TransactionTemplate,
) : AuthenticationProvider {
    override fun supports(authentication: Class<*>): Boolean = delegate.supports(authentication)

    override fun authenticate(authentication: Authentication): Authentication? {
        val code = (authentication as OAuth2AuthorizationCodeAuthenticationToken).code
        var rejected: OAuth2AuthenticationException? = null
        val result = transactionTemplate.execute {
            storageRepository.lockAuthorizationByCode(store.digestOf(code))
            try {
                delegate.authenticate(authentication)
            } catch (e: OAuth2AuthenticationException) {
                rejected = e
                null
            }
        }
        rejected?.let { throw it }
        return result
    }
}
