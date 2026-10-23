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
        // 웹 로그인·데스크톱 교환이 모두 여기를 지난다. 탈퇴가 로그인 수단을 지우므로 닿지 않아야 하는 방어선이다(APP-1378)
        if (!users.isActive(userId)) throw DeletedUserException()
        // 로그인 기록은 사용자 id·시각만(PRO-69, APP-1382). 세션과 같은 트랜잭션이라 발급이 롤백되면 같이 없다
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
