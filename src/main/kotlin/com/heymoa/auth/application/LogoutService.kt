package com.heymoa.auth.application

import com.heymoa.auth.application.dto.LogoutCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class LogoutService(
    private val sessionRepository: SessionRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: LogoutCommand) {
        val rawRefreshToken = command.refreshToken ?: return
        val hashedRefreshToken = refreshTokenGenerator.hash(rawRefreshToken)

        val session = sessionRepository.findByTokenForUpdate(hashedRefreshToken) ?: return
        session.revoke(Instant.now())

        log.info("로그아웃 완료: userId={}, sessionId={}", session.userId, session.id)
    }
}
