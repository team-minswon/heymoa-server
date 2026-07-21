package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.OAuthTokenClient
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
        persistToolConnectionHandler.upsert(decoded.userId, decoded.provider, token)
        return decoded.provider
    }
}
