package com.realillust.auth.application

import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.AccountProvider
import com.realillust.auth.domain.Session
import com.realillust.auth.domain.exception.RefreshTokenExpiredException
import com.realillust.auth.domain.exception.RefreshTokenMissingException
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import com.realillust.user.domain.exception.UserNotFoundException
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
    fun handleOAuth2Login(oauth2User: OAuth2User): LoginResult {
        val attributes = oauth2User.attributes
        val providerAccountId = attributes["sub"] as String
        val email = attributes["email"] as String?
        val name = attributes["name"] as String
        val image = attributes["picture"] as String?
        val emailVerified = attributes["email_verified"] as Boolean? ?: false

        val account = accountRepository.findByProviderAndProviderAccountId(
            provider = AccountProvider.GOOGLE,
            providerAccountId = providerAccountId,
        )

        val user = if (account == null) {
            val user = userRepository.save(
                User(
                    name = name,
                    email = email,
                    emailVerified = email != null && emailVerified,
                    image = image,
                ),
            )
            accountRepository.save(
                Account(
                    userId = user.id,
                    provider = AccountProvider.GOOGLE,
                    providerAccountId = providerAccountId,
                ),
            )
            user
        } else {
            userRepository.findById(account.userId)
                ?.apply {
                    updateProfile(
                        name = name,
                        email = email,
                        emailVerified = email != null && emailVerified,
                        image = image,
                    )
                }
                ?: throw UserNotFoundException()
        }

        val issuedAccessToken = tokenProvider.issueAccessToken(user.id)
        val refreshToken = refreshTokenGenerator.generate()
        val session = Session(
            userId = user.id,
            refreshTokenHash = refreshTokenGenerator.hash(refreshToken),
            expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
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
        val session = sessionRepository.findByRefreshTokenHashForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: throw RefreshTokenMissingException()

        if (!session.isActive(now)) {
            throw RefreshTokenExpiredException()
        }

        val nextRefreshToken = refreshTokenGenerator.generate()
        session.refreshTokenHash = refreshTokenGenerator.hash(nextRefreshToken)
        session.expiresAt = now.plus(authProperties.refreshToken.ttl)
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
        val session = sessionRepository.findByRefreshTokenHash(refreshTokenGenerator.hash(rawRefreshToken))
            ?: return

        sessionRepository.delete(session)
    }
}
