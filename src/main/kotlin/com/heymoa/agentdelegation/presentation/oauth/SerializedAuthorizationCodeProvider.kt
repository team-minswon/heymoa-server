package com.heymoa.agentdelegation.presentation.oauth

import com.heymoa.agentdelegation.application.AgentOAuthStorageRepository
import com.heymoa.agentdelegation.infra.oauth.DigestOAuth2AuthorizationStore
import org.springframework.security.authentication.AuthenticationProvider
import org.springframework.security.core.Authentication
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationCodeAuthenticationToken
import org.springframework.transaction.support.TransactionTemplate

/**
 * SAS 의 인가 코드 교환을 인가 기록 행 잠금 아래에서 돌린다(APP-886).
 *
 * SAS 는 코드를 읽어 「아직 안 쓰였다」고 판단한 뒤 토큰을 만들어 기록을 통째로 다시 쓴다. 같은 코드가 동시에 두 번 오면
 * 둘 다 안 쓰인 코드로 보고 토큰을 하나씩 내준다 — 재사용 감지(두 번째 교환이 앞서 나간 토큰을 무효로 하는 것)가 돌지
 * 않는다. 행을 먼저 잠그면 두 번째는 첫 번째가 커밋된 뒤 쓰인 코드를 읽고 재사용으로 처리된다.
 *
 * **거절도 커밋한다.** 재사용이면 SAS 가 앞서 나간 토큰을 무효로 저장한 **뒤** `invalid_grant` 를 던진다. 그 예외로
 * 롤백하면 무효화가 사라지므로, 트랜잭션 안에서 받아 두었다가 커밋한 뒤 다시 던진다.
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 SAS 의 코드 교환 처리를 감싸 끼운다.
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
