package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.dto.RefreshTokensResult
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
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
            ?: throw InvalidRefreshTokenException("리프레시 토큰에 해당하는 세션을 찾을 수 없습니다.")

        if (session.revokedAt != null) {
            throw InvalidRefreshTokenException(
                "폐기된 리프레시 토큰으로 재발급을 시도했습니다. userId=${session.userId} sessionId=${session.id} revokedAt=${session.revokedAt}",
            )
        }

        if (session.expiresAt <= now) {
            throw InvalidRefreshTokenException(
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

        val accessToken = tokenProvider.issueAccessToken(session.userId)
        // 갱신 성공은 정상 동작이라 사용자당 갱신 횟수만큼 쌓입니다. 추적이 필요할 때만
        // 레벨을 내려서 봅니다. 실패는 InvalidRefreshTokenException으로 WARN에 남습니다.
        log.debug("리프레시 토큰 재발급 완료: userId={}, sessionId={}", session.userId, session.id)

        return RefreshTokensResult(
            accessToken = accessToken,
            refreshToken = nextRefreshToken,
        )
    }
}
