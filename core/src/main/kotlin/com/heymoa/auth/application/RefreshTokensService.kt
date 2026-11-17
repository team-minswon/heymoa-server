package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.dto.RefreshTokensResult
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.application.exception.RefreshTokenFailureReason
import com.heymoa.auth.domain.Session
import com.heymoa.shared.infra.AuthProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Service
class RefreshTokensService(
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 락은 유지합니다. `Session` 에 `@Version` 이 없어 락 없이 갱신하면 같은 순간 커밋된 로그아웃의 `revokedAt` 을 null 로 되돌립니다. */
    @Transactional
    operator fun invoke(command: RefreshTokensCommand): RefreshTokensResult {
        val rawRefreshToken = command.refreshToken
            ?: throw InvalidRefreshTokenException(
                "리프레시 요청 쿠키에 리프레시 토큰이 없습니다.",
                reason = RefreshTokenFailureReason.MISSING_TOKEN,
            )
        val now = clock.instant()
        val hashedRefreshToken = refreshTokenGenerator.hash(rawRefreshToken)

        val session = sessionRepository.findByTokenForUpdate(hashedRefreshToken)
            ?: sessionRepository.findByPreviousTokenForUpdate(hashedRefreshToken)
            ?: throw InvalidRefreshTokenException(
                "리프레시 토큰에 해당하는 세션을 찾을 수 없습니다.",
                reason = RefreshTokenFailureReason.SESSION_NOT_FOUND,
            )

        session.requireUsable(now)

        val expiresAt = now.plus(authProperties.refreshToken.ttl)
        session.extend(expiresAt, command.ipAddress, command.userAgent)
        sessionRepository.save(session)

        log.debug("리프레시 토큰 재발급 완료: userId={}, sessionId={}", session.userId, session.id)

        return RefreshTokensResult(
            accessToken = tokenProvider.issueAccessToken(session.userId),
            refreshToken = rawRefreshToken,
            refreshTokenMaxAge = Duration.between(now, expiresAt),
        )
    }

    private fun Session.requireUsable(now: Instant) {
        if (revokedAt != null) {
            throw InvalidRefreshTokenException(
                "폐기된 리프레시 토큰으로 재발급을 시도했습니다.",
                reason = RefreshTokenFailureReason.REVOKED,
            )
        }

        if (expiresAt <= now) {
            throw InvalidRefreshTokenException(
                "만료된 리프레시 토큰으로 재발급을 시도했습니다.",
                reason = RefreshTokenFailureReason.EXPIRED,
            )
        }
    }
}
