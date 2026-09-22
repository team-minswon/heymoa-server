package com.heymoa.integration.application

import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.TokenEncryptor
import com.heymoa.integration.infra.dto.TokenResponse
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 갱신해 온 토큰을 **짧은 잠금 안에서만** 저장합니다.
 *
 * [GetToolAccessTokenHandler] 에서 갈라 놓은 이유가 트랜잭션입니다. 같은 클래스 안에서 부르면
 * `@Transactional` 이 프록시를 안 지나 **아무 트랜잭션도 안 열립니다.**
 */
@Component
class PersistRefreshedTokenHandler(
    private val repository: ToolConnectionRepository,
    private val tokenEncryptor: TokenEncryptor,
    private val clock: Clock,
) {
    /**
     * **나가 있는 동안 남이 먼저 갱신했으면 그쪽 것을 씁니다.**
     *
     * 잠금 밖에서 HTTP 를 하면 같은 워크스페이스의 요청 둘이 동시에 갱신을 부를 수 있습니다.
     * 그때 늦게 온 쪽이 자기 결과로 덮으면, 먼저 저장된 (그리고 이미 호출부가 들고 나간)
     * 토큰이 지워집니다. 잠금을 잡고 **다시 읽어** 아직 만료 상태일 때만 씁니다.
     *
     * ⚠️ 상대가 refresh token 을 회전시키면 진 쪽의 갱신 호출 자체가 실패할 수 있습니다.
     * 그건 그 사용자 한 번의 오류로 끝나고 다시 누르면 됩니다 — 잠금을 쥔 채 나가서 커넥션
     * 풀을 말리는 쪽이 **전체를 멈춥니다.**
     */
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
        return refreshed.accessToken
    }

    companion object {
        /** [GetToolAccessTokenHandler] 와 같은 값을 봐야 재확인이 뜻을 가집니다. */
        const val LEEWAY_SECONDS = 60L
    }
}
