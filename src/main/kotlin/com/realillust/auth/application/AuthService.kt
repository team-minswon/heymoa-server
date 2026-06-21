package com.realillust.auth.application

import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.Session
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import com.realillust.user.application.exception.UserNotFoundException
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
) {

    @Transactional
    fun handleOAuth2Login(
        oauth2User: OAuth2User,
        ipAddress: String?,
        userAgent: String?,
    ): LoginResult {
        val attributes = oauth2User.attributes
        val providerAccountId = attributes["sub"] as String
        val email =
            attributes["email"] as String? ?: throw IllegalArgumentException("Email is required for authentication")
        val name = attributes["name"] as String? ?: "Google User"
        val image = attributes["picture"] as String?
        val emailVerified = attributes["email_verified"] as Boolean? ?: false

        val account = accountRepository.findByProviderIdAndAccountId(
            providerId = "google",
            accountId = providerAccountId,
        )

        val user = if (account == null) {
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
                ?: throw UserNotFoundException()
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
        sessionRepository.save(session)

        return LoginResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = refreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
            user = com.realillust.auth.application.dto.AuthenticatedUserResult.from(user),
        )
    }

    @Transactional
    fun refresh(command: RefreshCommand): RefreshResult {
        val rawRefreshToken = command.refreshToken
            ?: throw RefreshTokenMissingException()
        val now = Instant.now()
        val session = sessionRepository.findByTokenForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: throw RefreshTokenMissingException()

        if (session.revokedAt != null) {
            throw RefreshTokenRevokedException()
        }
        if (session.expiresAt <= now) {
            throw RefreshTokenExpiredException()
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
        return RefreshResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = nextRefreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
        )
    }

    @Transactional
    fun logout(command: LogoutCommand) {
        val rawRefreshToken = command.refreshToken ?: return
        val session = sessionRepository.findByTokenForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: return

        session.revoke(Instant.now())
        sessionRepository.save(session)
    }
}
