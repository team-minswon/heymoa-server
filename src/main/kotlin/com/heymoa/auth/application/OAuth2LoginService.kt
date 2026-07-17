package com.heymoa.auth.application

import com.heymoa.auth.application.dto.IssueSignupTicketCommand
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.exception.EmailAlreadyRegisteredException
import com.heymoa.auth.application.exception.GoogleEmailNotVerifiedException
import com.heymoa.auth.domain.Session
import com.heymoa.common.application.EmailNormalizer
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class OAuth2LoginService(
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val sessionRepository: SessionRepository,
    private val authProperties: AuthProperties,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val issueSignupTicketHandler: IssueSignupTicketHandler,
    private val invitationReturnToParser: InvitationReturnToParser,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: OAuth2LoginCommand): OAuth2LoginResult {
        if (!command.emailVerified) {
            throw GoogleEmailNotVerifiedException()
        }

        val normalizedEmail = EmailNormalizer.normalize(command.email)
        val account = accountRepository.findByProviderIdAndAccountId(
            provider = command.provider,
            accountId = command.providerAccountId,
        )

        if (account == null) {
            if (userRepository.existsByNormalizedEmail(normalizedEmail)) {
                throw EmailAlreadyRegisteredException()
            }
            val issued = issueSignupTicketHandler(
                IssueSignupTicketCommand(
                    provider = command.provider,
                    providerAccountId = command.providerAccountId,
                    email = normalizedEmail,
                    name = command.name,
                    image = command.image,
                    invitationId = invitationReturnToParser.parseInvitationId(command.returnTo),
                ),
            )
            return OAuth2LoginResult.SignupRequired(signupTicket = issued.rawToken)
        }

        val user = userRepository.findById(account.userId)
            ?: throw UserNotFoundException("OAuth2 계정에 연결된 사용자를 찾을 수 없습니다.")
        val userId = requireNotNull(user.id) { "저장된 사용자의 ID가 없습니다." }
        val accessToken = tokenProvider.issueAccessToken(userId)
        val refreshToken = refreshTokenGenerator.generate()
        val savedSession = sessionRepository.save(
            Session(
                userId = userId,
                token = refreshTokenGenerator.hash(refreshToken),
                expiresAt = clock.instant().plus(authProperties.refreshToken.ttl),
                ipAddress = command.ipAddress,
                userAgent = command.userAgent,
            ),
        )
        log.info("OAuth2 로그인 성공: userId={}, sessionId={}", userId, savedSession.id)

        return OAuth2LoginResult.Authenticated(
            accessToken = accessToken,
            refreshToken = refreshToken,
            returnTo = command.returnTo,
        )
    }
}
