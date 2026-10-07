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

/**
 * SAS 의 refresh 갱신을 인가 기록 행 잠금 아래 한 트랜잭션에서 돌리고, 재사용을 감지한다(APP-887).
 *
 * 1. 받은 refresh 의 digest 로 인가 기록을 잠근다. SAS 는 잠그지 않아, 같은 refresh 가 동시에 두 번 오면 둘 다 현재
 *    값으로 읽고 각자 새 토큰을 만든다 — 잠그면 늦은 쪽은 바뀐 refresh 를 들고 온 것이 된다
 * 2. 현재 refresh 면 위임 판정을 먼저 하고(회수·유휴 만료·멤버십), SAS 갱신 뒤 옛 refresh 를 「바뀐 refresh」로 남긴다
 * 3. 현재 refresh 가 아니면 [AgentOAuthRefreshHandler.onStaleRefreshToken] 이 재사용을 판정한다. 어느 경우든 `invalid_grant`
 *
 * **거절도 커밋한다.** 재사용 회수는 오류를 돌려주기 전에 저장돼야 하므로, 트랜잭션 안에서 받아 두었다가 커밋한 뒤 다시
 * 던진다 — 코드 교환([SerializedAuthorizationCodeProvider])과 같다.
 *
 * **스프링 빈이 아니다.** [AgentOAuthSecurityConfig] 가 SAS 의 갱신 처리를 감싸 끼운다.
 */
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
        // 잠금을 기다린 뒤의 시각이다. 앞 요청이 교체를 끝낸 시각과 비교해야 유예가 잠금 대기에 먹히지 않는다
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
        // 바뀐 시각은 교체가 끝난 때다 — SAS 처리가 길어져도 그만큼 유예가 줄지 않는다
        refreshHandler.retire(stored, authorizationId, expiresAt, clock.instant())
        return refreshed
    }

    /**
     * 인증된 등록 클라이언트의 id. SAS 갱신 처리와 같이 진입에서 본다 — 클라이언트 인증 변환기가 요청을 못 읽으면
     * 로그인 쿠키가 만든 사용자 인증이 그대로 남아 있어, 재사용 판정까지 가면 안 된다. 현재 refresh 의 소유 대조는 SAS
     * 갱신 처리가 한다.
     */
    private fun authenticatedClientId(refresh: OAuth2RefreshTokenAuthenticationToken): String {
        val client = (refresh.principal as? OAuth2ClientAuthenticationToken)
            ?.takeIf { it.isAuthenticated }
            ?.registeredClient
            ?: throw OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT)
        return client.id
    }
}
