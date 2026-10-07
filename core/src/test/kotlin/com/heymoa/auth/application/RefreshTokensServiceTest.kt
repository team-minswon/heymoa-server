package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.application.exception.RefreshTokenFailureReason
import com.heymoa.auth.domain.Session
import com.heymoa.shared.infra.AuthProperties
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

class RefreshTokensServiceTest :
    DescribeSpec({
        val sessionRepository = mockk<SessionRepository>()
        val tokenProvider = mockk<TokenProvider>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val authProperties = mockk<AuthProperties>()
        val refreshProperties = mockk<AuthProperties.RefreshTokenProperties>()
        val now = Instant.parse("2026-10-05T08:00:00Z")
        val service = RefreshTokensService(
            sessionRepository,
            tokenProvider,
            refreshTokenGenerator,
            authProperties,
            Clock.fixed(now, ZoneOffset.UTC),
        )

        beforeEach {
            clearMocks(sessionRepository, tokenProvider, refreshTokenGenerator)
            every { sessionRepository.save(any()) } answers { firstArg() }
            every { authProperties.refreshToken } returns refreshProperties
            every { refreshProperties.ttl } returns Duration.ofDays(30)
        }

        fun session(
            previousToken: String? = null,
            createdAt: Instant = now.minus(Duration.ofDays(1)),
            expiresAt: Instant = now.plusSeconds(3_600),
        ) = Session.restore(
            id = "0HZX2K7M9Q4AD",
            userId = "0HZX2K7M9Q4AC",
            token = "current-hash",
            expiresAt = expiresAt,
            revokedAt = null,
            previousToken = previousToken,
            ipAddress = null,
            userAgent = null,
            createdAt = createdAt,
            updatedAt = createdAt,
        )

        fun presentsCurrentToken(session: Session) {
            every { refreshTokenGenerator.hash("raw-token") } returns "current-hash"
            every { sessionRepository.findByTokenForUpdate("current-hash") } returns session
            every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"
        }

        fun presentsPreviousToken(session: Session) {
            every { refreshTokenGenerator.hash("stale-token") } returns "previous-hash"
            every { sessionRepository.findByTokenForUpdate("previous-hash") } returns null
            every { sessionRepository.findByPreviousTokenForUpdate("previous-hash") } returns session
            every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"
        }

        describe("현재 토큰으로 갱신하면") {
            it("토큰 값은 그대로 두고 같은 원문과 새 access token 을 돌려준다") {
                val session = session()
                presentsCurrentToken(session)

                val result = service(RefreshTokensCommand("raw-token", "127.0.0.1", "test-agent"))

                result.accessToken shouldBe "next-access-token"
                // 받은 원문을 그대로 돌려줘야 컨트롤러가 같은 값으로 Max-Age 만 민다. 이 응답이
                // 사라져도 브라우저가 든 쿠키는 여전히 이 세션이다.
                result.refreshToken shouldBe "raw-token"
                session.token shouldBe "current-hash"
                session.ipAddress shouldBe "127.0.0.1"
                session.userAgent shouldBe "test-agent"
                session.expiresAt shouldBe now.plus(Duration.ofDays(30))
                result.refreshTokenMaxAge shouldBe Duration.ofDays(30)
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("직전 토큰 별칭이 남아 있어도 거두지 않는다") {
                val session = session(previousToken = "previous-hash")
                presentsCurrentToken(session)

                service(RefreshTokensCommand("raw-token", null, null))

                // 지우면 그 전에 다른 탭이 보낸 직전 값 요청이 뒤늦게 도착해 401 로 끝난다.
                session.previousToken shouldBe "previous-hash"
            }

            it("로그인한 지 아무리 오래됐어도 연장한다") {
                val session = session(createdAt = now.minus(Duration.ofDays(400)))
                presentsCurrentToken(session)

                service(RefreshTokensCommand("raw-token", null, null))

                session.expiresAt shouldBe now.plus(Duration.ofDays(30))
            }
        }

        describe("배포 전 회전으로 남은 직전 토큰으로 갱신하면") {
            it("회전하지 않고 같은 원문을 돌려주며 별칭을 유지한다") {
                val session = session(previousToken = "previous-hash")
                presentsPreviousToken(session)

                val result = service(RefreshTokensCommand("stale-token", null, null))

                result.accessToken shouldBe "next-access-token"
                result.refreshToken shouldBe "stale-token"
                session.token shouldBe "current-hash"
                // 이 브라우저가 든 것은 직전 값이다. 이 응답이 사라져도 같은 값으로 다시 온다.
                session.previousToken shouldBe "previous-hash"
                session.expiresAt shouldBe now.plus(Duration.ofDays(30))
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("폐기된 세션이면 거부한다") {
                val session = session(previousToken = "previous-hash").apply { revoke(now) }
                presentsPreviousToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
                }.reason shouldBe RefreshTokenFailureReason.REVOKED
            }
        }

        describe("리프레시 토큰을 검증하면") {
            it("쿠키가 없으면 거부한다") {
                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand(null, null, null))
                }.reason shouldBe RefreshTokenFailureReason.MISSING_TOKEN
                verify(exactly = 0) { sessionRepository.findByTokenForUpdate(any()) }
            }

            it("세션을 찾을 수 없으면 거부한다") {
                every { refreshTokenGenerator.hash("unknown") } returns "unknown-hash"
                every { sessionRepository.findByTokenForUpdate("unknown-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("unknown-hash") } returns null

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("unknown", null, null))
                }.reason shouldBe RefreshTokenFailureReason.SESSION_NOT_FOUND
            }

            it("폐기된 세션이면 거부한다") {
                val session = session().apply { revoke(now) }
                presentsCurrentToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("raw-token", null, null))
                }.reason shouldBe RefreshTokenFailureReason.REVOKED
            }

            it("만료 시각과 현재 시각이 같아도 거부한다") {
                val session = session(expiresAt = now)
                presentsCurrentToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("raw-token", null, null))
                }.reason shouldBe RefreshTokenFailureReason.EXPIRED
            }
        }
    })
