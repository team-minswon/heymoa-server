package com.heymoa.integration.application

import com.heymoa.common.infra.persistence.DbConstraint
import com.heymoa.common.infra.persistence.DbConstraint.Companion.violates
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.OAuthTokenClient
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

/**
 * OAuth 콜백 처리: state 검증(서명+nonce) → ADMIN 재검증 → authorization code 교환 → 연동 upsert.
 * ADMIN 재검증은 authorize~콜백 사이 권한 변동·오래된 state 재사용에 대비한다.
 * 외부 HTTP(토큰 교환)는 트랜잭션 밖에서 수행하고, 저장만 [PersistToolConnectionHandler]의 트랜잭션에서 처리한다.
 */
@Service
class CompleteToolConnectionService(
    private val oAuthStateHandler: OAuthStateHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val tokenClient: OAuthTokenClient,
    private val persistToolConnectionHandler: PersistToolConnectionHandler,
) {
    operator fun invoke(state: String, nonce: String?, code: String): ToolProvider {
        val decoded = oAuthStateHandler.verify(state, nonce)
        workspaceAccessHandler.requireAdmin(decoded.workspaceId, decoded.userId)
        val token = tokenClient.exchangeAuthorizationCode(decoded.provider, code)
        try {
            persistToolConnectionHandler.upsert(decoded.workspaceId, decoded.provider, decoded.userId, token)
        } catch (e: DataIntegrityViolationException) {
            // 동시 최초 콜백 경합: 두 트랜잭션이 모두 신규 삽입을 시도해 unique 제약에 걸린 경우.
            // upsert는 각자 트랜잭션이므로, 새 트랜잭션으로 재시도하면 이제 존재하는 행을 갱신한다.
            //
            // upsert 가 잠그는 것은 workspace+provider 다. 다른 제약이면 재시도해도 같은 이유로
            // 또 실패하므로 다시 던진다.
            if (!e.violates(DbConstraint.TOOL_CONNECTION_WORKSPACE_PROVIDER)) throw e
            persistToolConnectionHandler.upsert(decoded.workspaceId, decoded.provider, decoded.userId, token)
        }
        return decoded.provider
    }
}
