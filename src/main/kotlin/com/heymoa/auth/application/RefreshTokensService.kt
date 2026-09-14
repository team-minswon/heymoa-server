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
            ?: return acceptPreviousToken(hashedRefreshToken, now)

        return rotate(session, command, now)
    }

    private fun rotate(session: Session, command: RefreshTokensCommand, now: Instant): RefreshTokensResult {
        session.requireUsable(now)

        val nextRefreshToken = refreshTokenGenerator.generate()
        session.rotate(
            token = refreshTokenGenerator.hash(nextRefreshToken),
            expiresAt = now.plus(authProperties.refreshToken.ttl),
            previousTokenExpiresAt = now.plus(authProperties.refreshToken.rotationGrace),
            previousTokenHealUntil = now.plus(authProperties.refreshToken.healWindow),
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
     * 현재 토큰이 아니라 직전 토큰으로 온 요청을 처리합니다. 두 경우가 있습니다.
     *
     * **유예 안 — 경쟁.** 브라우저를 닫았다가 access token TTL 뒤에 돌아오면 복원된 탭이 동시에
     * 재발급을 칩니다. 회전은 하나만 이기므로 나머지는 이미 사라진 해시를 들고 옵니다. 여기서
     * 거부하면 web이 쿠키를 지워 로그인이 풀립니다 (APP-347). Auth0의 reuse interval, Okta의
     * grace period가 같은 장치입니다. **회전하지 않고 access token만 새로 줍니다** — 이긴 요청이
     * 이미 새 리프레시 쿠키를 심었고, 여기서 또 회전하면 그 쿠키가 무효가 됩니다.
     *
     * **유예 밖·복구 기한 안 — 유실.** 회전은 됐는데 그 응답을 받을 살아 있는 문서가 없었던
     * 경우입니다 (APP-599). 브라우저는 직전 토큰을 든 채 access 만료 시점에 돌아오는데 유예는
     * 이미 지났습니다. 거부하면 살아 있는 세션이 로그아웃으로 끝나므로 새 쌍을 내려 되돌립니다.
     *
     * 복구 기한 밖의 재사용만 RFC 6819 5.2.2.3이 말하는 침해로 봅니다.
     */
    private fun acceptPreviousToken(hashedRefreshToken: String, now: Instant): RefreshTokensResult {
        val session = sessionRepository.findByPreviousTokenForUpdate(hashedRefreshToken)
            ?: throw InvalidRefreshTokenException("리프레시 토큰에 해당하는 세션을 찾을 수 없습니다.")

        session.requireUsable(now)

        if (session.acceptsPreviousToken(now)) {
            log.debug("회전 유예 안의 재발급 요청: userId={}, sessionId={}", session.userId, session.id)

            return RefreshTokensResult(
                accessToken = tokenProvider.issueAccessToken(session.userId),
                refreshToken = null,
            )
        }

        if (!session.acceptsPreviousTokenForHeal(now)) {
            throw InvalidRefreshTokenException(
                "복구 기한을 넘긴 직전 리프레시 토큰으로 재발급을 시도했습니다. " +
                    "userId=${session.userId} sessionId=${session.id} " +
                    "previousTokenHealUntil=${session.previousTokenHealUntil}",
            )
        }

        return healUndelivered(session, now)
    }

    /**
     * rotate()를 쓰지 않습니다. rotate()는 previous를 배달 안 된 토큰으로 덮어 클라이언트가 든
     * 토큰을 두 세대 뒤로 밀고, 그러면 이 응답마저 유실됐을 때 다음 요청이 죽습니다. 운영에서
     * 유실된 토큰을 처음 들고 온 요청도 절반은 살아 있는 문서가 아니었습니다.
     */
    private fun healUndelivered(session: Session, now: Instant): RefreshTokensResult {
        val nextRefreshToken = refreshTokenGenerator.generate()
        session.reissueUndelivered(
            token = refreshTokenGenerator.hash(nextRefreshToken),
            expiresAt = now.plus(authProperties.refreshToken.ttl),
            previousTokenExpiresAt = now.plus(authProperties.refreshToken.rotationGrace),
        )
        // 이 건수가 곧 배달 실패 건수입니다. 오르면 회전을 일으키는 요청 종류를 줄일 차례입니다.
        log.warn("배달되지 못한 회전을 복구했습니다: userId={}, sessionId={}", session.userId, session.id)

        return RefreshTokensResult(
            accessToken = tokenProvider.issueAccessToken(session.userId),
            refreshToken = nextRefreshToken,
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
