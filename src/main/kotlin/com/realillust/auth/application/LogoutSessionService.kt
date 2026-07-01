package com.realillust.auth.application

import com.realillust.auth.application.dto.LogoutCommand
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class LogoutSessionService(
    private val sessionRepository: SessionRepository,
    private val refreshTokenGenerator: RefreshTokenGenerator,
) {
    @Transactional
    operator fun invoke(command: LogoutCommand) {
        val rawRefreshToken = command.refreshToken ?: return
        val session = sessionRepository.findByTokenForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: return

        session.revoke(Instant.now())
        sessionRepository.save(session)
        log.info("로그아웃 완료 userId={} sessionId={}", session.userId, session.id)
    }

    companion object {
        private val log = LoggerFactory.getLogger(LogoutSessionService::class.java)
    }
}
