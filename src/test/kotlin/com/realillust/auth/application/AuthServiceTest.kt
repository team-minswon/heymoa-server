package com.realillust.auth.application

import com.realillust.auth.application.dto.IssuedAccessToken
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.auth.domain.Account
import com.realillust.auth.domain.Session
import com.realillust.organization.application.OrganizationProvisioningHandler
import com.realillust.support.fixture.testAuthProperties
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import java.time.Instant

class AuthServiceTest :
    DescribeSpec({
        describe("리프레시 토큰 재발급") {
            it("리프레시 토큰이 없으면 세션을 조회하지 않고 예외를 던진다") {
                val fixture = authServiceFixture()

                shouldThrow<RefreshTokenMissingException> {
                    fixture.authService.refreshSessionTokens(
                        RefreshCommand(refreshToken = null, ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    fixture.sessionRepository.findByTokenForUpdate(any())
                    fixture.sessionRepository.save(any())
                }
            }

            it("저장된 세션이 없으면 missing 예외를 던진다") {
                val fixture = authServiceFixture()
                every { fixture.refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { fixture.sessionRepository.findByTokenForUpdate("hashed-refresh") } returns null

                shouldThrow<RefreshTokenMissingException> {
                    fixture.authService.refreshSessionTokens(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    fixture.sessionRepository.save(any())
                }
            }

            it("폐기된 세션이면 revoked 예외를 던지고 토큰을 회전하지 않는다") {
                val fixture = authServiceFixture()
                val session = Session(
                    userId = 1L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().plusSeconds(60),
                    revokedAt = Instant.now(),
                )
                every { fixture.refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { fixture.sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session

                shouldThrow<RefreshTokenRevokedException> {
                    fixture.authService.refreshSessionTokens(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    fixture.refreshTokenGenerator.generate()
                    fixture.sessionRepository.save(any())
                }
            }

            it("만료된 세션이면 expired 예외를 던지고 토큰을 회전하지 않는다") {
                val fixture = authServiceFixture()
                val session = Session(
                    userId = 1L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().minusSeconds(1),
                )
                every { fixture.refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { fixture.sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session

                shouldThrow<RefreshTokenExpiredException> {
                    fixture.authService.refreshSessionTokens(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    fixture.refreshTokenGenerator.generate()
                    fixture.sessionRepository.save(any())
                }
            }

            it("유효한 refresh token은 세션 토큰과 요청 메타데이터를 회전한다") {
                val fixture = authServiceFixture()
                val session = Session(
                    userId = 7L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().plusSeconds(60),
                    ipAddress = "old-ip",
                    userAgent = "old-agent",
                )
                every { fixture.refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { fixture.refreshTokenGenerator.generate() } returns "next-refresh"
                every { fixture.refreshTokenGenerator.hash("next-refresh") } returns "next-hashed-refresh"
                every { fixture.sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session
                every { fixture.sessionRepository.save(session) } returns session
                every { fixture.tokenProvider.issueAccessToken(7L) } returns IssuedAccessToken(
                    token = "access-token",
                    expiresInSeconds = 1800,
                )

                val result = fixture.authService.refreshSessionTokens(
                    RefreshCommand(refreshToken = "raw-refresh", ipAddress = "203.0.113.10", userAgent = "new-agent"),
                )

                result.accessToken shouldBe "access-token"
                result.refreshToken shouldBe "next-refresh"
                session.token shouldBe "next-hashed-refresh"
                session.ipAddress shouldBe "203.0.113.10"
                session.userAgent shouldBe "new-agent"
                verify(exactly = 1) {
                    fixture.sessionRepository.save(session)
                }
            }
        }

        describe("OAuth 신규 가입") {
            it("기본 조직 생성이 실패하면 세션을 만들지 않는다") {
                val fixture = authServiceFixture()
                val user = User(
                    name = "Rollback User",
                    email = "rollback-user@example.com",
                    emailVerified = true,
                    image = "https://example.com/google-rollback-user.png",
                )
                every {
                    fixture.accountRepository.findByProviderIdAndAccountId("google", "google-rollback-user")
                } returns null
                every { fixture.userRepository.save(any()) } returns user
                every { fixture.accountRepository.save(any()) } answers { firstArg<Account>() }
                every {
                    fixture.organizationProvisioningHandler.createDefaultOrganizationForNewUser(user.id, user.name)
                } throws IllegalStateException("organization creation failed")

                val exception = shouldThrow<IllegalStateException> {
                    fixture.authService.handleOAuth2Login(
                        oauth2User = googleUser(
                            sub = "google-rollback-user",
                            email = "rollback-user@example.com",
                            name = "Rollback User",
                        ),
                        ipAddress = "127.0.0.1",
                        userAgent = "test",
                    )
                }
                exception.message shouldBe "organization creation failed"

                verify(exactly = 0) {
                    fixture.refreshTokenGenerator.generate()
                    fixture.sessionRepository.save(any())
                    fixture.tokenProvider.issueAccessToken(any())
                }
            }
        }
    })

private data class AuthServiceFixture(
    val userRepository: UserRepository,
    val accountRepository: AccountRepository,
    val sessionRepository: SessionRepository,
    val tokenProvider: TokenProvider,
    val refreshTokenGenerator: RefreshTokenGenerator,
    val organizationProvisioningHandler: OrganizationProvisioningHandler,
    val authService: AuthService,
)

private fun authServiceFixture(): AuthServiceFixture {
    val userRepository = mockk<UserRepository>()
    val accountRepository = mockk<AccountRepository>()
    val sessionRepository = mockk<SessionRepository>()
    val tokenProvider = mockk<TokenProvider>()
    val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
    val organizationProvisioningHandler = mockk<OrganizationProvisioningHandler>()
    val authService = AuthService(
        userRepository = userRepository,
        accountRepository = accountRepository,
        sessionRepository = sessionRepository,
        tokenProvider = tokenProvider,
        refreshTokenGenerator = refreshTokenGenerator,
        authProperties = testAuthProperties(),
        organizationProvisioningHandler = organizationProvisioningHandler,
    )

    return AuthServiceFixture(
        userRepository = userRepository,
        accountRepository = accountRepository,
        sessionRepository = sessionRepository,
        tokenProvider = tokenProvider,
        refreshTokenGenerator = refreshTokenGenerator,
        organizationProvisioningHandler = organizationProvisioningHandler,
        authService = authService,
    )
}

private fun googleUser(sub: String, email: String, name: String): OAuth2User = DefaultOAuth2User(
    listOf(SimpleGrantedAuthority("ROLE_USER")),
    mapOf(
        "sub" to sub,
        "email" to email,
        "email_verified" to true,
        "name" to name,
        "picture" to "https://example.com/$sub.png",
    ),
    "sub",
)
