package com.heymoa.auth.presentation.api.security

import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.application.RealtimeTicketPort.Verification
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder

class RealtimeTicketAuthenticationFilterTest :
    DescribeSpec({
        val port = mockk<RealtimeTicketPort>()
        val filter = RealtimeTicketAuthenticationFilter(port)

        fun run(uri: String, ticket: String?) {
            val request = MockHttpServletRequest("GET", uri).apply { ticket?.let { setParameter("ticket", it) } }
            filter.doFilter(request, MockHttpServletResponse(), MockFilterChain())
        }

        afterEach { SecurityContextHolder.clearContext() }

        it("유효한 티켓이면 userId 로 인증을 세운다") {
            every { port.verify("good") } returns Verification.Valid("u1")
            run("/ws/transcriptions", "good")
            SecurityContextHolder.getContext().authentication?.name shouldBe "u1"
        }
        it("거절이면 인증을 세우지 않는다") {
            every { port.verify("bad") } returns Verification.Rejected("expired")
            run("/ws/transcriptions", "bad")
            SecurityContextHolder.getContext().authentication.shouldBeNull()
        }
        it("티켓이 없거나 소켓 경로가 아니면 검사하지 않는다") {
            run("/ws/transcriptions", null)
            run("/v1/users/me", "x")
            verify(exactly = 0) { port.verify("x") }
            SecurityContextHolder.getContext().authentication.shouldBeNull()
        }
    })
