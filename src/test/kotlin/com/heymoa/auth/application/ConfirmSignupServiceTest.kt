package com.heymoa.auth.application

import com.heymoa.auth.application.dto.ConfirmSignupCommand
import com.heymoa.auth.application.dto.ProvisionedGoogleUser
import com.heymoa.auth.application.exception.SignupConflictException
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.Session
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.auth.domain.SignupTicketState
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class ConfirmSignupServiceTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-18T00:00:00Z")
        val signupTicketRepository = mockk<SignupTicketRepository>()
        val signupTicketTokenHandler = mockk<SignupTicketTokenHandler>()
        val accountRepository = mockk<AccountRepository>()
        val userRepository = mockk<UserRepository>()
        val provisionGoogleUserHandler = mockk<ProvisionGoogleUserHandler>()
        val sessionRepository = mockk<SessionRepository>()
        val tokenProvider = mockk<TokenProvider>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val authProperties = mockk<AuthProperties>()
        val refreshProperties = mockk<AuthProperties.RefreshTokenProperties>()
        val service = ConfirmSignupService(
            signupTicketRepository = signupTicketRepository,
            signupTicketTokenHandler = signupTicketTokenHandler,
            accountRepository = accountRepository,
            userRepository = userRepository,
            provisionGoogleUserHandler = provisionGoogleUserHandler,
            sessionRepository = sessionRepository,
            tokenProvider = tokenProvider,
            refreshTokenGenerator = refreshTokenGenerator,
            authProperties = authProperties,
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )
        val command = ConfirmSignupCommand(
            rawSignupTicket = "raw-ticket",
            name = "  새 이름  ",
            ipAddress = "127.0.0.1",
            userAgent = "test-agent",
        )

        beforeEach {
            clearMocks(provisionGoogleUserHandler, recordedCalls = true, answers = false)
            every { authProperties.refreshToken } returns refreshProperties
            every { refreshProperties.ttl } returns Duration.ofDays(30)
            every { signupTicketTokenHandler.digest("raw-ticket") } returns "a".repeat(64)
        }

        describe("가입 확정") {
            it("티켓 정보와 요청 이름으로 가입 데이터를 만들고 티켓을 소비한다") {
                val ticket = ticket(now)
                val user = mockk<User> { every { id } returns "0HZX2K7M9Q4AC" }
                val provisionCommand = slot<com.heymoa.auth.application.dto.ProvisionGoogleUserCommand>()
                every { signupTicketRepository.findByTokenDigestForUpdate("a".repeat(64)) } returns ticket
                every { accountRepository.existsByProviderIdAndAccountId(AccountProvider.GOOGLE, "google-sub") } returns
                    false
                every { userRepository.existsByNormalizedEmail("user@example.com") } returns false
                every { provisionGoogleUserHandler(capture(provisionCommand)) } returns
                    ProvisionedGoogleUser(user, "0HZX2K7M9Q4AB")
                every { accountRepository.save(any()) } answers { firstArg() }
                every { tokenProvider.issueAccessToken("0HZX2K7M9Q4AC") } returns "access-token"
                every { refreshTokenGenerator.generate() } returns "refresh-token"
                every { refreshTokenGenerator.hash("refresh-token") } returns "refresh-digest"
                every { sessionRepository.save(any()) } answers { firstArg<Session>() }

                val result = service(command)

                provisionCommand.captured.email shouldBe "user@example.com"
                provisionCommand.captured.name shouldBe "새 이름"
                provisionCommand.captured.image shouldBe "https://example.com/profile.png"
                result.userId shouldBe "0HZX2K7M9Q4AC"
                result.defaultWorkspaceId shouldBe "0HZX2K7M9Q4AB"
                result.invitationId shouldBe "0HZX2K7M9Q4AD"
                result.accessToken shouldBe "access-token"
                result.refreshToken shouldBe "refresh-token"
                ticket.stateAt(now) shouldBe SignupTicketState.CONSUMED
                verify(exactly = 1) { accountRepository.save(match { it.accountId == "google-sub" }) }
            }

            it("계정이나 이메일이 이미 생겼으면 가입 충돌로 중단한다") {
                every { signupTicketRepository.findByTokenDigestForUpdate("a".repeat(64)) } returns ticket(now)
                every { accountRepository.existsByProviderIdAndAccountId(AccountProvider.GOOGLE, "google-sub") } returns
                    true

                shouldThrow<SignupConflictException> { service(command) }

                verify(exactly = 0) { provisionGoogleUserHandler(any()) }
            }
        }
    }) {
    companion object {
        private fun ticket(now: Instant): SignupTicket = SignupTicket.create(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-sub",
            email = "user@example.com",
            name = "Google 이름",
            image = "https://example.com/profile.png",
            invitationId = "0HZX2K7M9Q4AD",
            tokenDigest = "a".repeat(64),
            now = now,
            ttl = Duration.ofMinutes(10),
        )
    }
}
