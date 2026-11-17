package com.heymoa.common.presentation.api

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.springframework.mock.web.MockHttpServletRequest

/**
 * 클라이언트 IP 는 컨테이너가 복원한 `remoteAddr` 입니다. ALB 는 실제 주소를 `X-Forwarded-For` **뒤에** 덧붙이므로 첫 항목은
 * 위조될 수 있고, 신뢰 프록시를 떼는 일은 톰캣 `RemoteIpValve`(`server.forward-headers-strategy`)가 합니다.
 */
class ClientIpTest :
    DescribeSpec({
        describe("클라이언트 IP 를 뽑을 때") {
            it("위조된 X-Forwarded-For 가 있어도 remoteAddr 를 쓴다") {
                val request = MockHttpServletRequest().apply {
                    addHeader("X-Forwarded-For", "1.2.3.4, 10.0.0.1")
                    remoteAddr = "203.0.113.7"
                }

                clientIpOf(request) shouldBe "203.0.113.7"
            }

            it("헤더가 없으면 remoteAddr 를 쓴다") {
                val request = MockHttpServletRequest().apply { remoteAddr = "198.51.100.5" }

                clientIpOf(request) shouldBe "198.51.100.5"
            }
        }
    })
