package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.shared.domain.ToolProvider
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 같은 클래스 안에서 부르면 `@Transactional` 이 프록시를 지나지 않아 트랜잭션이 열리지 않으므로 따로 둡니다. */
@Component
class PersistRefreshedTokenHandler(
    private val repository: ToolConnectionRepository,
    private val tokenEncryptor: TokenEncryptionPort,
    private val clock: Clock,
) {
    @Transactional
    fun store(workspaceId: String, provider: ToolProvider, refreshed: TokenResponse): String {
        val connection = repository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider)
            ?: throw OAuthRefreshRequiredException("$provider 연동의 재인증이 필요합니다.")
        if (!connection.isAccessTokenExpired(clock.instant(), LEEWAY_SECONDS)) {
            return tokenEncryptor.decrypt(connection.encryptedAccessToken)
        }
        val expiresAt = refreshed.expiresInSeconds?.let { clock.instant().plusSeconds(it) }
        val newRefreshCipher = refreshed.refreshToken?.let { tokenEncryptor.encrypt(it) }
            ?: connection.encryptedRefreshToken
        connection.updateTokens(
            tokenEncryptor.encrypt(refreshed.accessToken),
            newRefreshCipher,
            expiresAt,
            refreshed.scope ?: connection.scope,
        )
        repository.save(connection)
        return refreshed.accessToken
    }

    companion object {
        const val LEEWAY_SECONDS = 60L
    }
}
