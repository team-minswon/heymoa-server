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
            every { refreshProperties.healWindow } returns Duration.ofHours(24)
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
                // 회전 응답이 유실되면 이 기한 안에서만 직전 토큰으로 되돌아올 수 있다.
                session.previousTokenHealUntil!! shouldBeGreaterThan Instant.now().plus(Duration.ofHours(23))
                session.ipAddress shouldBe "127.0.0.1"
                session.userAgent shouldBe "test-agent"
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("old-hash") }
            }
        }

        // previous와 current를 다른 해시로 둔다. 같은 값으로 두면 「직전 토큰으로 왔는데
        // 현재 토큰과 구분되는가」를 검사가 못 본다.
        fun rotatedSession(
            previousTokenExpiresAt: Instant,
            previousTokenHealUntil: Instant? = Instant.now().plus(Duration.ofHours(24)),
        ) = Session(
            userId = "0HZX2K7M9Q4AC",
            token = "previous-hash",
            expiresAt = Instant.now().plusSeconds(3_600),
        ).apply {
            rotate(
                token = "current-hash",
                expiresAt = Instant.now().plusSeconds(3_600),
                previousTokenExpiresAt = previousTokenExpiresAt,
                previousTokenHealUntil = previousTokenHealUntil,
                ipAddress = null,
                userAgent = null,
            )
        }

        fun presentsPreviousToken(raw: String, session: Session) {
            every { refreshTokenGenerator.hash(raw) } returns "previous-hash"
            every { sessionRepository.findByTokenForUpdate("previous-hash") } returns null
            every { sessionRepository.findByPreviousTokenForUpdate("previous-hash") } returns session
            every { tokenProvider.issueAccessToken(session.userId) } returns "next-access-token"
        }

        describe("회전 유예 안에서 직전 토큰으로 다시 요청하면") {
            it("회전하지 않고 access token만 새로 준다") {
                val session = rotatedSession(Instant.now().plusSeconds(60))
                presentsPreviousToken("raced-token", session)

                val result = service(RefreshTokensCommand("raced-token", null, null))

                result.accessToken shouldBe "next-access-token"
                // null이어야 컨트롤러가 리프레시 쿠키를 안 덮는다 — 경쟁에서 이긴 쪽이 이미 심었다.
                result.refreshToken shouldBe null
                session.token shouldBe "current-hash"
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("폐기된 세션이면 유예 안이어도 거부한다") {
                val session = rotatedSession(Instant.now().plusSeconds(60))
                    .apply { revoke(Instant.now()) }
                presentsPreviousToken("revoked-raced", session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("revoked-raced", null, null))
                }
            }
        }

        describe("유예를 넘긴 직전 토큰으로 요청하면") {
            it("복구 기한 안이면 새 쌍으로 치유하고 직전 토큰은 그대로 둔다") {
                val session = rotatedSession(Instant.now().minusSeconds(1))
                presentsPreviousToken("stale-token", session)
                every { refreshTokenGenerator.generate() } returns "healed-raw-token"
                every { refreshTokenGenerator.hash("healed-raw-token") } returns "healed-hash"

                val result = service(RefreshTokensCommand("stale-token", null, null))

                result.accessToken shouldBe "next-access-token"
                result.refreshToken shouldBe "healed-raw-token"
                session.token shouldBe "healed-hash"
                // 클라이언트가 실제로 든 것은 직전 토큰이다. 이 응답도 유실되면 같은 자리로 다시 온다.
                session.previousToken shouldBe "previous-hash"
                // 유예를 다시 켠다 — 60초 안에 다른 채널이 같은 토큰으로 오면 access만 받아야 이 쿠키가 산다.
                session.acceptsPreviousToken(Instant.now()) shouldBe true
                session.expiresAt shouldBeGreaterThan Instant.now().plus(Duration.ofDays(29))
            }

            it("치유 응답을 잃어도 같은 직전 토큰으로 다시 치유된다") {
                val session = rotatedSession(Instant.now().minusSeconds(1))
                // 첫 치유는 있었지만 그 응답이 유실됐고, 유예도 다시 지났다.
                session.reissueUndelivered(
                    token = "lost-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                    previousTokenExpiresAt = Instant.now().minusSeconds(1),
                )
                presentsPreviousToken("stale-token", session)
                every { refreshTokenGenerator.generate() } returns "healed-again-raw"
                every { refreshTokenGenerator.hash("healed-again-raw") } returns "healed-again-hash"

                val result = service(RefreshTokensCommand("stale-token", null, null))

                result.refreshToken shouldBe "healed-again-raw"
                session.token shouldBe "healed-again-hash"
                session.previousToken shouldBe "previous-hash"
            }

            it("치유 직후 60초 안의 두 번째 요청은 access만 받고 첫 치유의 토큰은 산다") {
                val session = rotatedSession(Instant.now().minusSeconds(1))
                presentsPreviousToken("stale-token", session)
                every { refreshTokenGenerator.generate() } returns "healed-raw-token"
                every { refreshTokenGenerator.hash("healed-raw-token") } returns "healed-hash"

                service(RefreshTokensCommand("stale-token", null, null))
                val second = service(RefreshTokensCommand("stale-token", null, null))

                second.refreshToken shouldBe null
                session.token shouldBe "healed-hash"
                verify(exactly = 1) { refreshTokenGenerator.generate() }
            }

            it("복구 기한을 넘겼으면 거부한다") {
                val session = rotatedSession(
                    previousTokenExpiresAt = Instant.now().minusSeconds(1),
                    previousTokenHealUntil = Instant.now().minusSeconds(1),
                )
                presentsPreviousToken("stale-token", session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("복구 기한이 없는 옛 세션이면 거부한다") {
                val session = rotatedSession(
                    previousTokenExpiresAt = Instant.now().minusSeconds(1),
                    previousTokenHealUntil = null,
                )
                presentsPreviousToken("stale-token", session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
            }

            it("폐기된 세션이면 복구 기한 안이어도 거부한다") {
                val session = rotatedSession(Instant.now().minusSeconds(1))
                    .apply { revoke(Instant.now()) }
                presentsPreviousToken("stale-token", session)

                shouldThrow<InvalidRefreshTokenException> {
                    service(RefreshTokensCommand("stale-token", null, null))
                }
                verify(exactly = 0) { refreshTokenGenerator.generate() }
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
