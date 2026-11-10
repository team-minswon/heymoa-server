package com.heymoa.common.presentation.api

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import org.springframework.mock.web.MockHttpServletRequest

/**
 * 클라이언트 IP 는 **컨테이너가 복원한 `remoteAddr`** 다. 헤더를 직접 읽지 않는다.
 *
 * `X-Forwarded-For` 의 첫 항목을 믿던 시절엔 클라이언트가 그 헤더를 붙여 보내면 ALB 가 진짜
 * 주소를 **뒤에** 덧붙이므로 첫 항목이 위조값이었다. 신뢰 프록시를 오른쪽부터 떼고 남는
 * 주소를 고르는 일은 톰캣 `RemoteIpValve` 가 하고(prod 의 `server.forward-headers-strategy`),
 * 여기는 그 결과만 쓴다.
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
