package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.OAuthTokenClient
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service

/**
 * OAuth 콜백 처리: state 검증(서명+nonce) → authorization code 교환 → 연동 upsert.
 * 외부 HTTP(토큰 교환)는 트랜잭션 밖에서 수행하고, 저장만 [PersistToolConnectionHandler]의 트랜잭션에서 처리한다.
 */
@Service
class CompleteToolConnectionService(
    private val oAuthStateHandler: OAuthStateHandler,
    private val tokenClient: OAuthTokenClient,
    private val persistToolConnectionHandler: PersistToolConnectionHandler,
) {
    operator fun invoke(state: String, nonce: String?, code: String): ToolProvider {
        val decoded = oAuthStateHandler.verify(state, nonce)
        val token = tokenClient.exchangeAuthorizationCode(decoded.provider, code)
        try {
            persistToolConnectionHandler.upsert(decoded.userId, decoded.provider, token)
        } catch (e: DataIntegrityViolationException) {
            // 동시 최초 콜백 경합: 두 트랜잭션이 모두 신규 삽입을 시도해 unique 제약에 걸린 경우.
            // upsert는 각자 트랜잭션이므로, 새 트랜잭션으로 재시도하면 이제 존재하는 행을 갱신한다.
            persistToolConnectionHandler.upsert(decoded.userId, decoded.provider, token)
        }
        return decoded.provider
    }
}
