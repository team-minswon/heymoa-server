package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.exception.DesktopLoginAdmissionUnavailableException
import com.heymoa.auth.application.exception.DesktopLoginRateLimitedException
import com.heymoa.auth.infra.DesktopLoginAdmission
import com.heymoa.auth.presentation.api.dto.DesktopLoginStartRequest
import com.heymoa.shared.infra.DesktopAuthProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.mock.web.MockHttpServletRequest

class DesktopLoginAdmissionTest :
    DescribeSpec({
        describe("데스크톱 로그인 저장 전 유입 제한") {
            it("저장소 장애에서는 flow 저장을 호출하지 않는다") {
                val redis = mockk<StringRedisTemplate>()
                every { redis.execute<Long>(any(), any(), *anyVararg()) } throws
                    DataAccessResourceFailureException("offline")
                val handler = mockk<DesktopAuthHandler>()
                val controller = DesktopAuthController(
                    handler,
                    DesktopLoginAdmission(redis, DesktopAuthProperties(), SimpleMeterRegistry()),
                    mockk(),
                    "https://api.test",
                )
                shouldThrow<DesktopLoginAdmissionUnavailableException> {
                    controller.start(DesktopLoginStartRequest("s".repeat(43), "c".repeat(43)), MockHttpServletRequest())
                }
                verify(exactly = 0) { handler.start(any(), any()) }
            }
            it("한도 초과에서는 flow 저장을 호출하지 않는다") {
                val admission = mockk<DesktopLoginAdmission>()
                every { admission.admit(any()) } throws DesktopLoginRateLimitedException(20)
                val handler = mockk<DesktopAuthHandler>()
                val controller = DesktopAuthController(handler, admission, mockk(), "https://api.test")
                shouldThrow<DesktopLoginRateLimitedException> {
                    controller.start(DesktopLoginStartRequest("s".repeat(43), "c".repeat(43)), MockHttpServletRequest())
                }
                verify(exactly = 0) { handler.start(any(), any()) }
            }
        }
    })
