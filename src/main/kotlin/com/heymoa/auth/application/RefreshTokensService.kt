package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.dto.RefreshTokensResult
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.domain.Session
import com.heymoa.common.presentation.api.security.AuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class RefreshTokensService(
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: RefreshTokensCommand): RefreshTokensResult {
        val rawRefreshToken = command.refreshToken
            ?: throw InvalidRefreshTokenException("리프레시 요청 쿠키에 리프레시 토큰이 없습니다.")
        val now = Instant.now()
        val hashedRefreshToken = refreshTokenGenerator.hash(rawRefreshToken)

        val session = sessionRepository.findByTokenForUpdate(hashedRefreshToken)
            ?: return replayWithinGrace(hashedRefreshToken, now)

        return rotate(session, command, now)
    }

    private fun rotate(session: Session, command: RefreshTokensCommand, now: Instant): RefreshTokensResult {
        session.requireUsable(now)

        val nextRefreshToken = refreshTokenGenerator.generate()
        session.rotate(
            token = refreshTokenGenerator.hash(nextRefreshToken),
            expiresAt = now.plus(authProperties.refreshToken.ttl),
            previousTokenExpiresAt = now.plus(authProperties.refreshToken.rotationGrace),
            ipAddress = command.ipAddress,
            userAgent = command.userAgent,
        )

        val accessToken = tokenProvider.issueAccessToken(session.userId)
        // 갱신 성공은 정상 동작이라 사용자당 갱신 횟수만큼 쌓입니다. 추적이 필요할 때만
        // 레벨을 내려서 봅니다. 실패는 InvalidRefreshTokenException으로 WARN에 남습니다.
        log.debug("리프레시 토큰 재발급 완료: userId={}, sessionId={}", session.userId, session.id)

        return RefreshTokensResult(accessToken = accessToken, refreshToken = nextRefreshToken)
    }

    /**
     * 방금 회전된 토큰으로 도착한 요청을 처리합니다 (회전 유예).
     *
     * 브라우저를 완전히 닫았다가 access token TTL이 지난 뒤 돌아오면 복원된 탭이 **동시에**
     * 재발급을 칩니다. 회전은 하나만 이기므로 나머지는 이미 사라진 해시를 들고 옵니다. 그건
     * 탈취가 아니라 경쟁인데, 여기서 거부하면 web이 쿠키를 지워 로그인이 풀립니다(APP-347).
     *
     * 유예로 경쟁을 흡수하는 것은 회전을 쓰는 곳의 표준입니다 — Auth0의 reuse interval,
     * Okta의 grace period, Cognito의 60초 창이 같은 것입니다. 유예 **밖의** 재사용만
     * RFC 6819 5.2.2.3이 말하는 침해로 봅니다.
     *
     * **회전하지 않고 access token만 새로 줍니다.** 저장된 것은 해시라 현재 리프레시 토큰의
     * 평문을 되돌려 줄 수 없고, 그럴 필요도 없습니다 — 경쟁에서 이긴 요청이 이미 새 리프레시
     * 쿠키를 같은 브라우저에 심었습니다. 여기서 또 회전하면 그 쿠키가 무효가 됩니다.
     */
    private fun replayWithinGrace(hashedRefreshToken: String, now: Instant): RefreshTokensResult {
        val session = sessionRepository.findByPreviousTokenForUpdate(hashedRefreshToken)
            ?: throw InvalidRefreshTokenException("리프레시 토큰에 해당하는 세션을 찾을 수 없습니다.")

        if (!session.acceptsPreviousToken(now)) {
            throw InvalidRefreshTokenException(
                "유예를 넘긴 직전 리프레시 토큰으로 재발급을 시도했습니다. " +
                    "userId=${session.userId} sessionId=${session.id} " +
                    "previousTokenExpiresAt=${session.previousTokenExpiresAt}",
            )
        }

        session.requireUsable(now)
        log.debug("회전 유예 안의 재발급 요청: userId={}, sessionId={}", session.userId, session.id)

        return RefreshTokensResult(
            accessToken = tokenProvider.issueAccessToken(session.userId),
            refreshToken = null,
        )
    }

    private fun Session.requireUsable(now: Instant) {
        if (revokedAt != null) {
            throw InvalidRefreshTokenException(
                "폐기된 리프레시 토큰으로 재발급을 시도했습니다. userId=$userId sessionId=$id revokedAt=$revokedAt",
            )
        }

        if (expiresAt <= now) {
            throw InvalidRefreshTokenException(
                "만료된 리프레시 토큰으로 재발급을 시도했습니다. userId=$userId sessionId=$id expiresAt=$expiresAt",
            )
        }
    }
}
