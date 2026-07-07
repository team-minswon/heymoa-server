package com.realillust.auth.application

import com.realillust.auth.application.dto.AuthenticatedUserResult
import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.OAuth2LoginCommand
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.Session
import com.realillust.organization.application.OrganizationProvisioningHandler
import com.realillust.user.application.UserRepository
import com.realillust.user.application.exception.UserNotFoundException
import com.realillust.user.domain.User
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class OAuth2LoginService(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val organizationProvisioningHandler: OrganizationProvisioningHandler,
) {
    @Transactional
    operator fun invoke(command: OAuth2LoginCommand): LoginResult {
        val account = accountRepository.findByProviderIdAndAccountId(
            providerId = "google",
            accountId = command.providerAccountId,
        )

        val isNewUser = account == null
        val user = if (isNewUser) {
            val user = userRepository.save(
                User(
                    name = command.name,
                    email = command.email,
                    emailVerified = command.emailVerified,
                    image = command.image,
                ),
            )
            accountRepository.save(
                Account(
                    userId = user.id,
                    providerId = "google",
                    accountId = command.providerAccountId,
                ),
            )
            organizationProvisioningHandler.createDefaultOrganizationForNewUser(
                userId = user.id,
                userName = user.name,
            )
            user
        } else {
            userRepository.findById(account.userId)
                ?.apply {
                    updateProfile(
                        name = command.name,
                        email = command.email,
                        emailVerified = command.emailVerified,
                        image = command.image,
                    )
                }
                ?: throw UserNotFoundException(
                    "OAuth 계정에 연결된 사용자를 찾을 수 없습니다. provider=google accountUserId=${account.userId}",
                )
        }

        val issuedAccessToken = tokenProvider.issueAccessToken(user.id)
        val refreshToken = refreshTokenGenerator.generate()
        val session = Session(
            userId = user.id,
            token = refreshTokenGenerator.hash(refreshToken),
            expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
            ipAddress = command.ipAddress,
            userAgent = command.userAgent,
        )
        val savedSession = sessionRepository.save(session)

        log.info(
            "OAuth2 로그인 성공 userId={} provider={} newUser={} sessionId={}",
            user.id,
            "google",
            isNewUser,
            savedSession.id,
        )

        return LoginResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = refreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
            user = AuthenticatedUserResult.from(user),
        )
    }

    companion object {
        private val log = LoggerFactory.getLogger(OAuth2LoginService::class.java)
    }
}
