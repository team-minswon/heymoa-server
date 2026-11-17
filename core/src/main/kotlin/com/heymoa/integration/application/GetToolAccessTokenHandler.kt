package com.heymoa.integration.application

import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.shared.domain.ToolProvider
import org.springframework.stereotype.Component
import java.time.Clock

/** `@Transactional` 을 두지 않습니다. 갱신 HTTP 를 트랜잭션 안에서 하면 행 잠금과 Hikari 커넥션을 그 왕복 내내 쥐어 풀이 마릅니다. */
@Component
class GetToolAccessTokenHandler(
    private val repository: ToolConnectionRepository,
    private val tokenClient: OAuthTokenPort,
    private val tokenEncryptor: TokenEncryptionPort,
    private val persistRefreshedToken: PersistRefreshedTokenHandler,
    private val clock: Clock,
) {
    fun invoke(workspaceId: String, provider: ToolProvider): String? {
        val connection = repository.findByWorkspaceIdAndProvider(workspaceId, provider) ?: return null
        if (!connection.isAccessTokenExpired(clock.instant(), PersistRefreshedTokenHandler.LEEWAY_SECONDS)) {
            return tokenEncryptor.decrypt(connection.encryptedAccessToken)
        }
        val refreshCipher = connection.encryptedRefreshToken
            ?: throw OAuthRefreshRequiredException("$provider 연동의 재인증이 필요합니다.")
        val refreshed = tokenClient.refreshAccessToken(provider, tokenEncryptor.decrypt(refreshCipher))
        return persistRefreshedToken.store(workspaceId, provider, refreshed)
    }
}
