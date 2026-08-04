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
            every { refreshProperties.rotationGrace } returns Duration.ofSeconds(60)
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
                // 직전 해시를 남겨야 경쟁에서 진 요청이 같은 세션임을 판정할 수 있다.
                session.previousToken shouldBe "old-hash"
                session.previousTokenExpiresAt!! shouldBeGreaterThan Instant.now().plusSeconds(30)
                session.ipAddress shouldBe "127.0.0.1"
                session.userAgent shouldBe "test-agent"
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("old-hash") }
            }
        }

        describe("회전 유예 안에서 직전 토큰으로 다시 요청하면") {
            fun rotatedSession(previousTokenExpiresAt: Instant) = Session(
                userId = "0HZX2K7M9Q4AC",
                token = "current-hash",
                expiresAt = Instant.now().plusSeconds(3_600),
            ).apply {
                rotate(
                    token = "current-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                    previousTokenExpiresAt = previousTokenExpiresAt,
                    ipAddress = null,
                    userAgent = null,
                )
            }

            it("회전하지 않고 access token만 새로 준다") {
                val session = rotatedSession(Instant.now().plusSeconds(60))
                every { refreshTokenGenerator.hash("raced-token") } returns "current-hash"
                every { sessionRepository.findByTokenForUpdate("current-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("current-hash") } returns session
                every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"

                val result = service(RefreshTokensCommand("raced-token", null, null))

                result.accessToken shouldBe "next-access-token"
                // null이어야 컨트롤러가 리프레시 쿠키를 안 덮는다 — 경쟁에서 이긴 쪽이 이미 심었다.
                result.refreshToken shouldBe null
                session.token shouldBe "current-hash"
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("유예를 넘겼으면 거부한다") {
                val session = rotatedSession(Instant.now().minusSeconds(1))
                every { refreshTokenGenerator.hash("stale-token") } returns "current-hash"
                every { sessionRepository.findByTokenForUpdate("current-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("current-hash") } returns session

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("폐기된 세션이면 유예 안이어도 거부한다") {
                val session = rotatedSession(Instant.now().plusSeconds(60))
                    .apply { revoke(Instant.now()) }
                every { refreshTokenGenerator.hash("revoked-raced") } returns "current-hash"
                every { sessionRepository.findByTokenForUpdate("current-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("current-hash") } returns session

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("revoked-raced", null, null))
                }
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
                every { sessionRepository.findByPreviousTokenForUpdate("unknown-hash") } returns null

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("unknown", null, null))
                }
            }

            it("폐기된 세션이면 거부한다") {
                val session = Session(
                    "0HZX2K7M9Q4AC",
                    "revoked-hash",
                    Instant.now().plusSeconds(3_600),
                ).apply { revoke(Instant.now()) }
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
