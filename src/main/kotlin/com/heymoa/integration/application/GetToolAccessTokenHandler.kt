package com.heymoa.integration.application

import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.OAuthTokenClient
import com.heymoa.integration.infra.TokenEncryptor
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * agent 채팅(APP-74)에 넘길 단기 access token을 발급한다. 만료 임박이면 refresh grant로 갱신·재암호화한다.
 * 연동이 없으면 null(해당 도구 미연동). refresh token이 없는데 만료면 재연동 필요 예외.
 */
@Component
class GetToolAccessTokenHandler(
    private val repository: ToolConnectionRepository,
    private val tokenClient: OAuthTokenClient,
    private val tokenEncryptor: TokenEncryptor,
    private val clock: Clock,
) {
    @Transactional
    fun invoke(workspaceId: String, provider: ToolProvider): String? {
        val connection = repository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider) ?: return null
        if (!connection.isAccessTokenExpired(clock.instant(), LEEWAY_SECONDS)) {
            return tokenEncryptor.decrypt(connection.encryptedAccessToken)
        }
        val refreshCipher = connection.encryptedRefreshToken
            ?: throw OAuthRefreshRequiredException("$provider 연동의 재인증이 필요합니다.")
        val refreshed = tokenClient.refreshAccessToken(provider, tokenEncryptor.decrypt(refreshCipher))
        val expiresAt = refreshed.expiresInSeconds?.let { clock.instant().plusSeconds(it) }
        val newRefreshCipher = refreshed.refreshToken?.let { tokenEncryptor.encrypt(it) } ?: refreshCipher
        connection.updateTokens(
            tokenEncryptor.encrypt(refreshed.accessToken),
            newRefreshCipher,
            expiresAt,
            refreshed.scope ?: connection.scope,
        )
        return refreshed.accessToken
    }

    companion object {
        private const val LEEWAY_SECONDS = 60L
    }
}
