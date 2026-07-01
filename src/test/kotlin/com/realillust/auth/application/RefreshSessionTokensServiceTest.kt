package com.realillust.auth.application

import com.realillust.auth.application.dto.IssuedAccessToken
import com.realillust.auth.application.dto.RefreshCommand
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.auth.domain.Session
import com.realillust.support.fixture.testAuthProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class RefreshSessionTokensServiceTest :
    DescribeSpec({
        describe("리프레시 토큰 재발급") {
            it("리프레시 토큰이 없으면 세션을 조회하지 않고 예외를 던진다") {
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = RefreshSessionTokensService(
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                )

                shouldThrow<RefreshTokenMissingException> {
                    service(
                        RefreshCommand(refreshToken = null, ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    sessionRepository.findByTokenForUpdate(any())
                    sessionRepository.save(any())
                }
            }

            it("저장된 세션이 없으면 누락 예외를 던진다") {
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = RefreshSessionTokensService(
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                )

                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns null

                shouldThrow<RefreshTokenMissingException> {
                    service(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    sessionRepository.save(any())
                }
            }

            it("폐기된 세션이면 폐기 예외를 던지고 토큰을 회전하지 않는다") {
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = RefreshSessionTokensService(
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                )

                val session = Session(
                    userId = 1L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().plusSeconds(60),
                    revokedAt = Instant.now(),
                )
                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session

                shouldThrow<RefreshTokenRevokedException> {
                    service(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    refreshTokenGenerator.generate()
                    sessionRepository.save(any())
                }
            }

            it("만료된 세션이면 만료 예외를 던지고 토큰을 회전하지 않는다") {
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = RefreshSessionTokensService(
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                )

                val session = Session(
                    userId = 1L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().minusSeconds(1),
                )
                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session

                shouldThrow<RefreshTokenExpiredException> {
                    service(
                        RefreshCommand(refreshToken = "raw-refresh", ipAddress = "127.0.0.1", userAgent = "test"),
                    )
                }

                verify(exactly = 0) {
                    refreshTokenGenerator.generate()
                    sessionRepository.save(any())
                }
            }

            it("유효한 리프레시 토큰은 세션 토큰과 요청 메타데이터를 회전한다") {
                val sessionRepository = mockk<SessionRepository>()
                val tokenProvider = mockk<TokenProvider>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = RefreshSessionTokensService(
                    sessionRepository = sessionRepository,
                    tokenProvider = tokenProvider,
                    refreshTokenGenerator = refreshTokenGenerator,
                    authProperties = testAuthProperties(),
                )

                val session = Session(
                    userId = 7L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().plusSeconds(60),
                    ipAddress = "old-ip",
                    userAgent = "old-agent",
                )
                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { refreshTokenGenerator.generate() } returns "next-refresh"
                every { refreshTokenGenerator.hash("next-refresh") } returns "next-hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session
                every { sessionRepository.save(session) } returns session
                every { tokenProvider.issueAccessToken(7L) } returns IssuedAccessToken(
                    token = "access-token",
                    expiresInSeconds = 1800,
                )

                val result = service(
                    RefreshCommand(refreshToken = "raw-refresh", ipAddress = "203.0.113.10", userAgent = "new-agent"),
                )

                result.accessToken shouldBe "access-token"
                result.refreshToken shouldBe "next-refresh"
                session.token shouldBe "next-hashed-refresh"
                session.ipAddress shouldBe "203.0.113.10"
                session.userAgent shouldBe "new-agent"
                verify(exactly = 1) {
                    sessionRepository.save(session)
                }
            }
        }
    })
