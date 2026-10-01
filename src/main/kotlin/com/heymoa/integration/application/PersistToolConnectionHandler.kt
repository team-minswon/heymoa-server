package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.dto.TokenResponse
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.WorkspaceMemberChangeHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** provider 토큰 응답을 암호화해 워크스페이스 연동을 upsert한다. 여러 연동 서비스가 공유하는 재사용 컴포넌트. */
@Component
class PersistToolConnectionHandler(
    private val repository: ToolConnectionRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val clock: Clock,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun upsert(workspaceId: String, provider: ToolProvider, connectedByUserId: String, token: TokenResponse) {
        // 콜백은 ADMIN 을 토큰 교환(외부 HTTP) **전에** 확인했다. 그 사이 추방·강등됐으면 여기서 막아야 떠난 사람의
        // 연동이 남지 않는다(APP-782). 나가기·추방과 같은 워크스페이스 락을 먼저 잡아 순서를 세운다 — 락 순서도
        // 그쪽과 같게 워크스페이스 → 연동 행이다
        workspaceMemberChangeHandler.lock(workspaceId)
        workspaceAccessHandler.requireAdmin(workspaceId, connectedByUserId)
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
            // 토큰과 scope 값은 남기지 않는다 (rule logging). 만료 시각만 운영에 필요하다.
            log.info(
                "도구 재연동: workspaceId={}, provider={}, connectedByUserId={}, expiresAt={}",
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
                "도구 연동: workspaceId={}, provider={}, connectedByUserId={}, expiresAt={}",
                workspaceId,
                provider,
                connectedByUserId,
                expiresAt,
            )
        }
    }
}
