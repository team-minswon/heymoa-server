package com.heymoa.auth.application

import com.heymoa.auth.application.dto.IssuedSignupTicket
import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.application.exception.EmailAlreadyRegisteredException
import com.heymoa.auth.application.exception.GoogleEmailNotVerifiedException
import com.heymoa.auth.domain.Account
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class OAuth2LoginServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")
        val userRepository = mockk<UserRepository>()
        val accountRepository = mockk<AccountRepository>()
        val sessionRepository = mockk<SessionRepository>()
        val authProperties = mockk<AuthProperties>()
        val refreshProperties = mockk<AuthProperties.RefreshTokenProperties>()
        val tokenProvider = mockk<TokenProvider>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val issueSignupTicketHandler = mockk<IssueSignupTicketHandler>()
        val parser = InvitationReturnToParser()
        val service = OAuth2LoginService(
            userRepository = userRepository,
            accountRepository = accountRepository,
            sessionRepository = sessionRepository,
            authProperties = authProperties,
            tokenProvider = tokenProvider,
            refreshTokenGenerator = refreshTokenGenerator,
            issueSignupTicketHandler = issueSignupTicketHandler,
            invitationReturnToParser = parser,
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )

        beforeEach {
            clearMocks(
                userRepository,
                accountRepository,
                sessionRepository,
                tokenProvider,
                refreshTokenGenerator,
                issueSignupTicketHandler,
                answers = false,
                recordedCalls = true,
            )
            every { authProperties.refreshToken } returns refreshProperties
            every { refreshProperties.ttl } returns Duration.ofDays(30)
        }

        describe("Google OAuth 로그인을 처리할 때") {
            it("검증되지 않은 이메일을 거부한다") {
                shouldThrow<GoogleEmailNotVerifiedException> {
                    service(command(emailVerified = false))
                }

                verify(exactly = 0) { accountRepository.findByProviderIdAndAccountId(any(), any()) }
            }

            it("신규 계정은 가입 티켓만 발급한다") {
                every { accountRepository.findByProviderIdAndAccountId(AccountProvider.GOOGLE, "google-sub") } returns
                    null
                every { userRepository.existsByNormalizedEmail("user@example.com") } returns false
                every { issueSignupTicketHandler(any()) } returns IssuedSignupTicket("raw-signup-ticket")

                val result = service(command(returnTo = "/invitations/0HZX2K7M9Q4AB"))

                result shouldBe OAuth2LoginResult.SignupRequired("raw-signup-ticket")
                verify(exactly = 1) {
                    issueSignupTicketHandler(
                        match {
                            it.email == "user@example.com" &&
                                it.invitationId == "0HZX2K7M9Q4AB"
                        },
                    )
                }
                verify(exactly = 0) { sessionRepository.save(any()) }
                verify(exactly = 0) { accountRepository.save(any()) }
            }

            it("신규 provider account와 같은 이메일 사용자가 있으면 자동 연결하지 않는다") {
                every { accountRepository.findByProviderIdAndAccountId(AccountProvider.GOOGLE, "google-sub") } returns
                    null
                every { userRepository.existsByNormalizedEmail("user@example.com") } returns true

                shouldThrow<EmailAlreadyRegisteredException> { service(command()) }

                verify(exactly = 0) { issueSignupTicketHandler(any()) }
            }

            it("기존 계정은 세션을 만들고 원래 returnTo와 인증 토큰을 반환한다") {
                val account = mockk<Account> { every { userId } returns "0HZX2K7M9Q4AB" }
                val user = mockk<User> { every { id } returns "0HZX2K7M9Q4AB" }
                every { accountRepository.findByProviderIdAndAccountId(AccountProvider.GOOGLE, "google-sub") } returns
                    account
                every { userRepository.findById("0HZX2K7M9Q4AB") } returns user
                every { tokenProvider.issueAccessToken("0HZX2K7M9Q4AB") } returns "access-token"
                every { refreshTokenGenerator.generate() } returns "refresh-token"
                every { refreshTokenGenerator.hash("refresh-token") } returns "refresh-digest"
                every { sessionRepository.save(any()) } answers { firstArg<Session>() }

                val result = service(command(returnTo = "/workspaces"))

                result shouldBe OAuth2LoginResult.Authenticated(
                    accessToken = "access-token",
                    refreshToken = "refresh-token",
                    returnTo = "/workspaces",
                )
                verify(exactly = 1) {
                    sessionRepository.save(
                        match {
                            it.userId == "0HZX2K7M9Q4AB" &&
                                it.expiresAt == now.plus(Duration.ofDays(30))
                        },
                    )
                }
                verify(exactly = 0) { issueSignupTicketHandler(any()) }
            }
        }
    }) {
    companion object {
        private fun command(emailVerified: Boolean = true, returnTo: String = "/") = OAuth2LoginCommand(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = " USER@EXAMPLE.COM ",
            emailVerified = emailVerified,
            name = "사용자",
            image = null,
            ipAddress = "127.0.0.1",
            userAgent = "test-agent",
            returnTo = returnTo,
        )
    }
}
