package com.heymoa.integration.application

import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.OAuthTokenClient
import com.heymoa.integration.infra.TokenEncryptor
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * agent 채팅(APP-74)에 넘길 단기 access token을 발급한다. 만료 임박이면 refresh grant로 갱신·재암호화한다.
 * 연동이 없으면 null(해당 도구 미연동). refresh token이 없는데 만료면 재연동 필요 예외.
 *
 * **`@Transactional` 이 없는 것이 이 클래스의 요점이다.** 갱신은 상대에게 나가는 HTTP 이고,
 * 그것을 트랜잭션 안에서 하면 `SELECT FOR NO KEY UPDATE` 로 잡은 행 잠금과 **Hikari 커넥션을 그
 * 왕복 내내 쥔다.** 풀이 10(기본값)이라 같은 순간 갱신이 열 건이면 풀이 비고, 그때부터는
 * 이 연동과 아무 상관 없는 요청까지 DB 를 못 잡는다 — 상대 한 곳이 느려진 것이 **서비스
 * 전체 정지**가 된다.
 *
 * 그래서 셋으로 나눈다: 잠금 없이 읽고 → 잠금 밖에서 갱신하고 → [PersistRefreshedTokenHandler]
 * 가 짧은 잠금 안에서 저장한다. 그 사이에 남이 먼저 갱신했을 경우는 저장 쪽이 처리한다.
 */
@Component
class GetToolAccessTokenHandler(
    private val repository: ToolConnectionRepository,
    private val tokenClient: OAuthTokenClient,
    private val tokenEncryptor: TokenEncryptor,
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
