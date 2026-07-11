package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.user.domain.User
import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class OAuth2LoginService(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val authProperties: AuthProperties,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: OAuth2LoginCommand): OAuth2LoginResult {
        val account = accountRepository.findByProviderIdAndAccountId(
            provider = command.provider,
            accountId = command.providerAccountId,
        )

        val isNewUser = account == null
        val user = if (isNewUser) {
            val savedUser = userRepository.save(
                User(
                    name = command.name,
                    email = command.email,
                    image = command.image,
                ),
            )
            savedUser
        } else {
            userRepository.findById(account.userId)
                ?: throw UserNotFoundException(
                    "OAuth2 계정에 연결된 사용자를 찾을 수 없습니다. " +
                        "provider=${command.providerAccountId}, providerAccountId=${command.providerAccountId}",
                )
        }
        val userId = requireNotNull(user.id) { "저장된 사용자의 ID가 생성되지 않았습니다." }
        accountRepository.save(
            Account(
                userId = userId,
                provider = AccountProvider.GOOGLE,
                accountId = command.providerAccountId,
            ),
        )

        val accessToken = tokenProvider.issueAccessToken(userId)
        val refreshToken = refreshTokenGenerator.generate()
        val session = Session(
            userId = userId,
            token = refreshTokenGenerator.hash(refreshToken),
            expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
            ipAddress = command.ipAddress,
            userAgent = command.userAgent,
        )
        val savedSession = sessionRepository.save(session)

        log.info("OAuth2 로그인 성공 userId={} sessionId={} isNewUser={}", userId, savedSession.id, isNewUser)

        return OAuth2LoginResult(accessToken = accessToken, refreshToken = refreshToken)
    }
}
