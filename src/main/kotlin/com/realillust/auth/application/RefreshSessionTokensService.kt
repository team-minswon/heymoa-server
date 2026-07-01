package com.realillust.auth.application

import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class RefreshSessionTokensService(
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) {
    @Transactional
    operator fun invoke(command: RefreshCommand): RefreshResult {
        val rawRefreshToken = command.refreshToken
            ?: throw RefreshTokenMissingException("리프레시 요청 쿠키에 리프레시 토큰이 없습니다.")
        val now = Instant.now()
        val session = sessionRepository.findByTokenForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: throw RefreshTokenMissingException("리프레시 토큰에 해당하는 세션을 찾을 수 없습니다.")

        if (session.revokedAt != null) {
            throw RefreshTokenRevokedException(
                "폐기된 리프레시 토큰으로 재발급을 시도했습니다. userId=${session.userId} sessionId=${session.id} revokedAt=${session.revokedAt}",
            )
        }
        if (session.expiresAt <= now) {
            throw RefreshTokenExpiredException(
                "만료된 리프레시 토큰으로 재발급을 시도했습니다. userId=${session.userId} sessionId=${session.id} expiresAt=${session.expiresAt}",
            )
        }

        val nextRefreshToken = refreshTokenGenerator.generate()
        session.rotate(
            token = refreshTokenGenerator.hash(nextRefreshToken),
            expiresAt = now.plus(authProperties.refreshToken.ttl),
            ipAddress = command.ipAddress,
            userAgent = command.userAgent,
        )
        sessionRepository.save(session)

        val issuedAccessToken = tokenProvider.issueAccessToken(session.userId)
        log.info("리프레시 토큰 회전 완료 userId={} sessionId={}", session.userId, session.id)
        return RefreshResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = nextRefreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
        )
    }

    companion object {
        private val log = LoggerFactory.getLogger(RefreshSessionTokensService::class.java)
    }
}
