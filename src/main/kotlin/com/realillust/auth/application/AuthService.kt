package com.realillust.auth.application

import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.Session
import com.realillust.organization.application.OrganizationProvisioningHandler
import com.realillust.user.application.UserRepository
import com.realillust.user.application.exception.UserNotFoundException
import com.realillust.user.domain.User
import org.slf4j.LoggerFactory
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class AuthService(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val organizationProvisioningHandler: OrganizationProvisioningHandler,
) {

    @Transactional
    fun handleOAuth2Login(oauth2User: OAuth2User, ipAddress: String?, userAgent: String?): LoginResult {
        val attributes = oauth2User.attributes
        val providerAccountId = attributes["sub"] as String
        val email = attributes["email"] as String?
            ?: throw IllegalArgumentException("Email is required for authentication")
        val name = attributes["name"] as String? ?: "Google User"
        val image = attributes["picture"] as String?
        val emailVerified = attributes["email_verified"] as Boolean? ?: false

        val account = accountRepository.findByProviderIdAndAccountId(
            providerId = "google",
            accountId = providerAccountId,
        )

        val isNewUser = account == null
        val user = if (isNewUser) {
            val user = userRepository.save(
                User(
                    name = name,
                    email = email,
                    emailVerified = emailVerified,
                    image = image,
                ),
            )
            accountRepository.save(
                Account(
                    userId = user.id,
                    providerId = "google",
                    accountId = providerAccountId,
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
                        name = name,
                        email = email,
                        emailVerified = emailVerified,
                        image = image,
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
            ipAddress = ipAddress,
            userAgent = userAgent,
        )
        val savedSession = sessionRepository.save(session)

        log.info(
            "oauth2_login_succeeded userId={} provider={} newUser={} sessionId={}",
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
            user = com.realillust.auth.application.dto.AuthenticatedUserResult.from(user),
        )
    }

    @Transactional
    fun refreshSessionTokens(command: RefreshCommand): RefreshResult {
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
        log.info("refresh_token_rotated userId={} sessionId={}", session.userId, session.id)
        return RefreshResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = nextRefreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
        )
    }

    @Transactional
    fun logoutSession(command: LogoutCommand) {
        val rawRefreshToken = command.refreshToken ?: return
        val session = sessionRepository.findByTokenForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: return

        session.revoke(Instant.now())
        sessionRepository.save(session)
        log.info("logout_succeeded userId={} sessionId={}", session.userId, session.id)
    }

    companion object {
        private val log = LoggerFactory.getLogger(AuthService::class.java)
    }
}
