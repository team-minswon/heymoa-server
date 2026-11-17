package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.exception.DeletedUserException
import com.heymoa.auth.domain.Session
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class IssueSessionHandler(
    private val repository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val generator: RefreshTokenGenerator,
    private val properties: AuthProperties,
    private val clock: Clock,
    private val users: UserRepository,
    private val loginRecords: LoginRecordRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun issue(userId: String, ipAddress: String?, userAgent: String?): OAuth2LoginResult {
        if (!users.isActive(userId)) throw DeletedUserException()
        loginRecords.record(userId, clock.instant())
        val refresh = generator.generate()
        val session = repository.save(
            Session.create(
                userId,
                generator.hash(refresh),
                clock.instant().plus(properties.refreshToken.ttl),
                ipAddress,
                userAgent,
            ),
        )
        afterCommit { log.info("OAuth2 로그인 완료: userId={}, sessionId={}", userId, session.id) }
        return OAuth2LoginResult(tokenProvider.issueAccessToken(userId), refresh, userId)
    }
}
