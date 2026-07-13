package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.domain.Session
import com.heymoa.common.presentation.api.security.AuthProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Duration
import java.time.Instant

class RefreshTokensServiceTest :
    DescribeSpec({
        val sessionRepository = mockk<SessionRepository>()
        val tokenProvider = mockk<TokenProvider>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val authProperties = mockk<AuthProperties>()
        val refreshProperties = mockk<AuthProperties.RefreshTokenProperties>()
        val service = RefreshTokensService(
            sessionRepository,
            tokenProvider,
            refreshTokenGenerator,
            authProperties,
        )

        beforeEach {
            clearMocks(sessionRepository, tokenProvider, refreshTokenGenerator)
            every { authProperties.refreshToken } returns refreshProperties
            every { refreshProperties.ttl } returns Duration.ofDays(30)
        }

        describe("유효한 리프레시 토큰을 갱신하면") {
            it("세션 토큰과 접속 정보를 회전하고 새 토큰을 반환한다") {
                val session = Session(
                    userId = "0HZX2K7M9Q4AC",
                    token = "old-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                )
                every { refreshTokenGenerator.hash("raw-token") } returns "old-hash"
                every { sessionRepository.findByTokenForUpdate("old-hash") } returns session
                every { refreshTokenGenerator.generate() } returns "next-raw-token"
                every { refreshTokenGenerator.hash("next-raw-token") } returns "next-hash"
                every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"

                val result = service(
                    RefreshTokensCommand("raw-token", "127.0.0.1", "test-agent"),
                )

                result.accessToken shouldBe "next-access-token"
                result.refreshToken shouldBe "next-raw-token"
                session.token shouldBe "next-hash"
                session.ipAddress shouldBe "127.0.0.1"
                session.userAgent shouldBe "test-agent"
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("old-hash") }
            }
        }

        describe("리프레시 토큰을 검증하면") {
            it("쿠키가 없으면 거부한다") {
                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand(null, null, null))
                }
                verify(exactly = 0) { sessionRepository.findByTokenForUpdate(any()) }
            }

            it("세션을 찾을 수 없으면 거부한다") {
                every { refreshTokenGenerator.hash("unknown") } returns "unknown-hash"
                every { sessionRepository.findByTokenForUpdate("unknown-hash") } returns null

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("unknown", null, null))
                }
            }

            it("폐기된 세션이면 거부한다") {
                val session = Session(
                    "0HZX2K7M9Q4AC",
                    "revoked-hash",
                    Instant.now().plusSeconds(3_600),
                    revokedAt = Instant.now(),
                )
                every { refreshTokenGenerator.hash("revoked") } returns "revoked-hash"
                every { sessionRepository.findByTokenForUpdate("revoked-hash") } returns session

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("revoked", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("만료된 세션이면 거부한다") {
                val session = Session(
                    "0HZX2K7M9Q4AC",
                    "expired-hash",
                    Instant.now().minusSeconds(1),
                )
                every { refreshTokenGenerator.hash("expired") } returns "expired-hash"
                every { sessionRepository.findByTokenForUpdate("expired-hash") } returns session

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("expired", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }
        }
    })
