package com.realillust.auth.application

import com.realillust.auth.application.dto.AuthenticatedUserResult
import com.realillust.auth.application.dto.GoogleLoginCommand
import com.realillust.auth.application.dto.GoogleUserInfo
import com.realillust.auth.application.dto.LoginResult
import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.dto.RefreshResult
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.AccountProvider
import com.realillust.auth.domain.Session
import com.realillust.auth.domain.exception.RefreshTokenExpiredException
import com.realillust.auth.domain.exception.RefreshTokenMissingException
import com.realillust.auth.domain.exception.RefreshTokenReusedException
import com.realillust.auth.domain.exception.RefreshTokenRevokedException
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import com.realillust.user.domain.exception.UserNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.*

@Service
class AuthService(
    private val googleOAuthClient: GoogleOAuthClient,
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
) {

    @Transactional
    fun loginWithGoogleCode(code: String, userAgent: String?): LoginResult {
        val googleUser = googleOAuthClient.authenticate(code)
        val account = accountRepository.findByProviderAndProviderAccountId(
            provider = AccountProvider.GOOGLE,
            providerAccountId = googleUser.providerAccountId,
        )

        val user = if (account == null) {
            createUserAndAccount(googleUser)
        } else {
            userRepository.findById(account.userId)
                ?.apply {
                    updateProfile(
                        name = googleUser.name,
                        email = googleUser.email,
                        emailVerifiedAt = emailVerifiedAt(googleUser),
                        profileImageUrl = googleUser.profileImageUrl,
                    )
                }
                ?: throw UserNotFoundException()
        }

        val issuedAccessToken = tokenProvider.issueAccessToken(user.id)
        val refreshToken = refreshTokenGenerator.generate()
        val session = Session(
            sessionFamilyId = UUID.randomUUID().toString(),
            userId = user.id,
            refreshTokenHash = refreshTokenGenerator.hash(refreshToken),
            expiresAt = Instant.now().plus(authProperties.refreshToken.ttl),
            userAgent = userAgent,
        )
        sessionRepository.save(session)

        return LoginResult(
            accessToken = issuedAccessToken.token,
            accessTokenExpiresInSeconds = issuedAccessToken.expiresInSeconds,
            refreshToken = refreshToken,
            refreshTokenMaxAgeSeconds = authProperties.refreshToken.ttl.seconds,
            user = AuthenticatedUserResult.from(user),
        )
    }

    @Transactional
    fun refresh(command: RefreshCommand): RefreshResult {
        val rawRefreshToken = command.refreshToken
            ?: throw RefreshTokenMissingException()
        val now = Instant.now()
        val session = sessionRepository.findByRefreshTokenHashForUpdate(refreshTokenGenerator.hash(rawRefreshToken))
            ?: throw RefreshTokenMissingException()

        when {
            session.rotatedAt != null -> {
                revokeActiveSessionsInFamily(session.sessionFamilyId, now)
                throw RefreshTokenReusedException()
            }

            session.revokedAt != null -> throw RefreshTokenRevokedException()
            !session.expiresAt.isAfter(now) -> throw RefreshTokenExpiredException()
        }

        session.rotate(now)
        sessionRepository.save(session)

        val nextRefreshToken = refreshTokenGenerator.generate()
        val nextSession = Session(
            sessionFamilyId = session.sessionFamilyId,
            userId = session.userId,
            refreshTokenHash = refreshTokenGenerator.hash(nextRefreshToken),
            expiresAt = now.plus(authProperties.refreshToken.ttl),
            userAgent = command.userAgent,
        )
        sessionRepository.save(nextSession)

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
        val now = Instant.now()
        val session = sessionRepository.findByRefreshTokenHash(refreshTokenGenerator.hash(rawRefreshToken))
            ?: return

        if (session.isActive(now)) {
            session.revoke(now)
            sessionRepository.save(session)
        }
    }

    private fun createUserAndAccount(googleUser: GoogleUserInfo): User {
        val user = userRepository.save(
            User(
                name = googleUser.name,
                email = googleUser.email,
                emailVerifiedAt = emailVerifiedAt(googleUser),
                profileImageUrl = googleUser.profileImageUrl,
            ),
        )
        accountRepository.save(
            Account(
                userId = user.id,
                provider = AccountProvider.GOOGLE,
                providerAccountId = googleUser.providerAccountId,
                email = googleUser.email,
            ),
        )
        return user
    }

    private fun revokeActiveSessionsInFamily(sessionFamilyId: String, now: Instant) {
        sessionRepository.findActiveBySessionFamilyId(sessionFamilyId, now)
            .forEach {
                it.revoke(now)
                sessionRepository.save(it)
            }
    }

    private fun emailVerifiedAt(googleUser: GoogleUserInfo): Instant? {
        return if (googleUser.email != null && googleUser.emailVerified) {
            Instant.now()
        } else {
            null
        }
    }

}
