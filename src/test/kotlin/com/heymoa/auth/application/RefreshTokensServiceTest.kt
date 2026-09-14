package com.heymoa.auth.application

import com.heymoa.auth.application.dto.RefreshTokensCommand
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.domain.Session
import com.heymoa.common.presentation.api.security.AuthProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.test.util.ReflectionTestUtils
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
            every { refreshProperties.absoluteTtl } returns Duration.ofDays(90)
        }

        // createdAt 은 저장될 때 채워진다. 여기서는 저장이 없으니 직접 둔다 — 절대 상한의 기준점이다.
        fun session(
            previousToken: String? = null,
            previousTokenExpiresAt: Instant? = Instant.now().minusSeconds(1),
            createdAt: Instant = Instant.now().minus(Duration.ofDays(1)),
            expiresAt: Instant = Instant.now().plusSeconds(3_600),
        ) = Session(
            userId = "0HZX2K7M9Q4AC",
            token = "current-hash",
            expiresAt = expiresAt,
            previousToken = previousToken,
            previousTokenExpiresAt = previousTokenExpiresAt,
        ).also { ReflectionTestUtils.setField(it, "createdAt", createdAt) }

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
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
                result.refreshTokenExpiresAt shouldBe session.expiresAt
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("경쟁 유예가 지난 직전 토큰 별칭을 거둔다") {
                val session = session(previousToken = "previous-hash")
                presentsCurrentToken(session)

                service(RefreshTokensCommand("raw-token", null, null))

                // 쿠키 저장소는 브라우저당 하나다. 현재 값을 든 브라우저는 직전 값을 들고 있지 않다.
                session.previousToken.shouldBeNull()
            }

            it("경쟁 유예 안이면 별칭을 아직 거두지 않는다") {
                // 배포 직전 회전이 현재 값을 심었어도, 다른 탭이 먼저 보낸 요청은 직전 값을 들고 뒤늦게 온다.
                val session = session(
                    previousToken = "previous-hash",
                    previousTokenExpiresAt = Instant.now().plusSeconds(60),
                )
                presentsCurrentToken(session)

                service(RefreshTokensCommand("raw-token", null, null))

                session.previousToken shouldBe "previous-hash"
            }

            it("절대 상한을 넘어서는 연장하지 않는다") {
                val createdAt = Instant.now().minus(Duration.ofDays(89))
                val session = session(createdAt = createdAt)
                presentsCurrentToken(session)

                service(RefreshTokensCommand("raw-token", null, null))

                session.expiresAt shouldBe createdAt.plus(Duration.ofDays(90))
                session.expiresAt shouldBeLessThan Instant.now().plus(Duration.ofDays(2))
            }

            it("절대 상한을 넘긴 세션은 거부한다") {
                val session = session(createdAt = Instant.now().minus(Duration.ofDays(91)))
                presentsCurrentToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("raw-token", null, null))
                }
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
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("폐기된 세션이면 거부한다") {
                val session = session(previousToken = "previous-hash").apply { revoke(Instant.now()) }
                presentsPreviousToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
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
                val session = session().apply { revoke(Instant.now()) }
                presentsCurrentToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("raw-token", null, null))
                }
            }

            it("만료된 세션이면 거부한다") {
                val session = session(expiresAt = Instant.now().minusSeconds(1))
                presentsCurrentToken(session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("raw-token", null, null))
                }
            }
        }
    })
