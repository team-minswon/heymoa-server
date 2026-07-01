package com.realillust.auth.application

import com.realillust.auth.application.dto.LogoutCommand
import com.realillust.auth.domain.Session
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class LogoutSessionServiceTest :
    DescribeSpec({
        describe("로그아웃") {
            it("리프레시 토큰이 없으면 세션을 조회하거나 폐기하지 않는다") {
                val sessionRepository = mockk<SessionRepository>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = LogoutSessionService(sessionRepository, refreshTokenGenerator)

                service(LogoutCommand(refreshToken = null))

                verify(exactly = 0) {
                    sessionRepository.findByTokenForUpdate(any())
                    sessionRepository.save(any())
                }
            }

            it("유효한 리프레시 토큰이 있으면 세션을 폐기 처리하고 저장한다") {
                val sessionRepository = mockk<SessionRepository>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = LogoutSessionService(sessionRepository, refreshTokenGenerator)

                val session = Session(
                    userId = 1L,
                    token = "hashed-refresh",
                    expiresAt = Instant.now().plusSeconds(60),
                )
                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns session
                every { sessionRepository.save(session) } returns session

                service(LogoutCommand(refreshToken = "raw-refresh"))

                verify(exactly = 1) { sessionRepository.save(session) }
                // revokedAt 이 설정됐는지 확인
                assert(session.revokedAt != null) { "revokedAt이 설정되어야 합니다" }
            }

            it("토큰에 해당하는 세션이 없으면 아무것도 하지 않는다") {
                val sessionRepository = mockk<SessionRepository>()
                val refreshTokenGenerator = mockk<RefreshTokenGenerator>()
                val service = LogoutSessionService(sessionRepository, refreshTokenGenerator)

                every { refreshTokenGenerator.hash("raw-refresh") } returns "hashed-refresh"
                every { sessionRepository.findByTokenForUpdate("hashed-refresh") } returns null

                service(LogoutCommand(refreshToken = "raw-refresh"))

                verify(exactly = 0) { sessionRepository.save(any()) }
            }
        }
    })
