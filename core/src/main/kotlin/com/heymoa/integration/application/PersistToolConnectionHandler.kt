package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class PersistToolConnectionHandler(
    private val repository: ToolConnectionRepository,
    private val tokenEncryptor: TokenEncryptionPort,
    private val clock: Clock,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun upsert(workspaceId: String, provider: ToolProvider, connectedByUserId: String, token: TokenResponse) {
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, connectedByUserId)
        val expiresAt = token.expiresInSeconds?.let { clock.instant().plusSeconds(it) }
        val encryptedAccessToken = tokenEncryptor.encrypt(token.accessToken)
        val existing = repository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider)
        // 재연동 때 provider 가 refresh token·scope 를 다시 주지 않을 수 있어, 없으면 기존 값을 보존합니다
        val encryptedRefreshToken = token.refreshToken?.let { tokenEncryptor.encrypt(it) }
            ?: existing?.encryptedRefreshToken
        val scope = token.scope ?: existing?.scope
        if (existing != null) {
            existing.reconnect(connectedByUserId, encryptedAccessToken, encryptedRefreshToken, expiresAt, scope)
            repository.save(existing)
            log.info(
                "도구 재연동 완료: workspaceId={}, provider={}, userId={}, expiresAt={}",
                workspaceId,
                provider,
                connectedByUserId,
                expiresAt,
            )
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
            log.info(
                "도구 연동 완료: workspaceId={}, provider={}, userId={}, expiresAt={}",
                workspaceId,
                provider,
                connectedByUserId,
                expiresAt,
            )
        }
    }
}
