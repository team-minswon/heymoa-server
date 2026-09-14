package com.heymoa.auth.application

import com.heymoa.auth.application.dto.LogoutCommand
import com.heymoa.auth.domain.Session
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class LogoutServiceTest :
    DescribeSpec({
        val sessionRepository = mockk<SessionRepository>()
        val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
        val service = LogoutService(sessionRepository, refreshTokenGenerator)

        beforeEach {
            clearMocks(sessionRepository, refreshTokenGenerator)
        }

        describe("로그아웃하면") {
            it("존재하는 세션을 폐기한다") {
                val session = Session(
                    userId = "0HZX2K7M9Q4AC",
                    token = "token-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                )
                every { refreshTokenGenerator.hash("raw-token") } returns "token-hash"
                every { sessionRepository.findByTokenForUpdate("token-hash") } returns session

                service(LogoutCommand("raw-token"))

                session.revokedAt.shouldNotBeNull()
            }

            // 회전 응답을 잃은 브라우저는 직전 토큰을 들고 로그아웃한다. 여기서 못 찾으면 세션이
            // 살아남아, 보관된 직전 토큰으로 다시 치유될 수 있다.
            it("직전 토큰으로 로그아웃해도 그 세션을 폐기한다") {
                val session = Session(
                    userId = "0HZX2K7M9Q4AC",
                    token = "previous-hash",
                    expiresAt = Instant.now().plusSeconds(3_600),
                ).apply {
                    rotate(
                        token = "current-hash",
                        expiresAt = Instant.now().plusSeconds(3_600),
                        previousTokenExpiresAt = Instant.now().minusSeconds(1),
                        previousTokenHealUntil = Instant.now().plusSeconds(3_600),
                        ipAddress = null,
                        userAgent = null,
                    )
                }
                every { refreshTokenGenerator.hash("stale-token") } returns "previous-hash"
                every { sessionRepository.findByTokenForUpdate("previous-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("previous-hash") } returns session

                service(LogoutCommand("stale-token"))

                session.revokedAt.shouldNotBeNull()
            }

            it("리프레시 쿠키가 없어도 성공한다") {
                service(LogoutCommand(null))

                verify(exactly = 0) { refreshTokenGenerator.hash(any()) }
                verify(exactly = 0) { sessionRepository.findByTokenForUpdate(any()) }
            }

            it("대응하는 세션이 없어도 성공한다") {
                every { refreshTokenGenerator.hash("unknown") } returns "unknown-hash"
                every { sessionRepository.findByTokenForUpdate("unknown-hash") } returns null
                every { sessionRepository.findByPreviousTokenForUpdate("unknown-hash") } returns null

                service(LogoutCommand("unknown"))

                verify(exactly = 1) { sessionRepository.findByTokenForUpdate("unknown-hash") }
                verify(exactly = 1) { sessionRepository.findByPreviousTokenForUpdate("unknown-hash") }
            }
        }
    })
