package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.dto.TokenResponse
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** provider 토큰 응답을 암호화해 워크스페이스 연동을 upsert한다. 여러 연동 서비스가 공유하는 재사용 컴포넌트. */
@Component
class PersistToolConnectionHandler(
    private val repository: ToolConnectionRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val clock: Clock,
) {
    @Transactional
    fun upsert(workspaceId: String, provider: ToolProvider, connectedByUserId: String, token: TokenResponse) {
        val expiresAt = token.expiresInSeconds?.let { clock.instant().plusSeconds(it) }
        val encryptedAccessToken = tokenEncryptor.encrypt(token.accessToken)
        val existing = repository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider)
        // 재연동 시 provider가 refresh token / scope를 재발급·재고지하지 않을 수 있다 → 없으면 기존 값을 보존한다.
        val encryptedRefreshToken = token.refreshToken?.let { tokenEncryptor.encrypt(it) }
            ?: existing?.encryptedRefreshToken
        val scope = token.scope ?: existing?.scope
        if (existing != null) {
            // 재연동 — 수행한 ADMIN으로 connectedBy도 갱신한다 (다른 ADMIN이 재연동하는 경우).
            existing.reconnect(connectedByUserId, encryptedAccessToken, encryptedRefreshToken, expiresAt, scope)
        } else {
            repository.save(
                ToolConnection.create(
                    workspaceId,
                    provider,
                    connectedByUserId,
                    encryptedAccessToken,
                    encryptedRefreshToken,
                    expiresAt,
                    scope,
                ),
            )
        }
    }
}
