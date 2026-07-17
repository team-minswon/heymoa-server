package com.heymoa.auth.application

import com.heymoa.auth.application.dto.ConfirmSignupCommand
import com.heymoa.auth.application.dto.ConfirmSignupResult
import com.heymoa.auth.application.dto.ProvisionGoogleUserCommand
import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.application.exception.ExpiredSignupTicketException
import com.heymoa.auth.application.exception.InvalidSignupTicketException
import com.heymoa.auth.application.exception.SignupConflictException
import com.heymoa.auth.application.exception.SignupTicketRequiredException
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.Session
import com.heymoa.auth.domain.SignupTicketState
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.application.UserRepository
import jakarta.transaction.Transactional
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class ConfirmSignupService(
    private val signupTicketRepository: SignupTicketRepository,
    private val signupTicketTokenHandler: SignupTicketTokenHandler,
    private val accountRepository: AccountRepository,
    private val userRepository: UserRepository,
    private val provisionGoogleUserHandler: ProvisionGoogleUserHandler,
    private val sessionRepository: SessionRepository,
    private val tokenProvider: TokenProvider,
    private val refreshTokenGenerator: RefreshTokenGenerator,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(command: ConfirmSignupCommand): ConfirmSignupResult {
        val rawToken = command.rawSignupTicket?.takeIf { it.isNotBlank() }
            ?: throw SignupTicketRequiredException()
        val ticket = signupTicketRepository.findByTokenDigestForUpdate(
            signupTicketTokenHandler.digest(rawToken),
        ) ?: throw InvalidSignupTicketException()
        val now = clock.instant()
        when (ticket.stateAt(now)) {
            SignupTicketState.USABLE -> Unit
            SignupTicketState.EXPIRED -> throw ExpiredSignupTicketException()
            SignupTicketState.CONSUMED -> throw ConsumedSignupTicketException()
        }

        if (
            accountRepository.existsByProviderIdAndAccountId(ticket.provider, ticket.providerAccountId) ||
            userRepository.existsByNormalizedEmail(ticket.email)
        ) {
            throw SignupConflictException()
        }

        val provisioned = provisionGoogleUserHandler(
            ProvisionGoogleUserCommand(
                email = ticket.email,
                name = normalizeName(command.name),
                image = ticket.image,
            ),
        )
        val userId = requireNotNull(provisioned.user.id) { "저장된 사용자의 ID가 없습니다." }
        accountRepository.save(
            Account(
                userId = userId,
                provider = ticket.provider,
                accountId = ticket.providerAccountId,
            ),
        )

        val accessToken = tokenProvider.issueAccessToken(userId)
        val refreshToken = refreshTokenGenerator.generate()
        sessionRepository.save(
            Session(
                userId = userId,
                token = refreshTokenGenerator.hash(refreshToken),
                expiresAt = now.plus(authProperties.refreshToken.ttl),
                ipAddress = command.ipAddress,
                userAgent = command.userAgent,
            ),
        )
        ticket.consume(now)

        return ConfirmSignupResult(
            userId = userId,
            defaultWorkspaceId = provisioned.defaultWorkspaceId,
            invitationId = ticket.invitationId,
            accessToken = accessToken,
            refreshToken = refreshToken,
        )
    }

    private fun normalizeName(value: String): String = value.trim().also {
        require(it.isNotEmpty() && it.length <= 100) { "이름은 1~100자여야 합니다." }
    }
}
