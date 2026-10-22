package com.heymoa.common.presentation.api.logging

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldHaveLength
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class MdcRequestFilterTest :
    DescribeSpec({

        // 예전 키. 다시 심기면 잡으려고 문자열로 둔다.
        val clientIpKey = "clientIp"
        val filter = MdcRequestFilter()

        /** 체인이 도는 **그 순간**의 MDC를 잡아 둔다. 필터가 finally에서 지우기 때문이다. */
        fun runWith(request: HttpServletRequest): Map<String, String?> {
            val captured = mutableMapOf<String, String?>()
            val chain = FilterChain { _, _ ->
                captured[MdcRequestFilter.REQUEST_ID] = MDC.get(MdcRequestFilter.REQUEST_ID)
                captured[clientIpKey] = MDC.get(clientIpKey)
                captured[MdcRequestFilter.USER_AGENT] = MDC.get(MdcRequestFilter.USER_AGENT)
            }
            filter.doFilter(request, MockHttpServletResponse() as HttpServletResponse, chain)
            return captured
        }

        describe("요청 맥락을 MDC에 심으면") {
            it("요청마다 상관 ID를 심는다") {
                val captured = runWith(MockHttpServletRequest())

                captured[MdcRequestFilter.REQUEST_ID]!!.shouldHaveLength(16)
            }

            it("들어온 X-Request-Id를 이어받는다") {
                val request = MockHttpServletRequest()
                request.addHeader("X-Request-Id", "trace-from-edge")

                val captured = runWith(request)

                captured[MdcRequestFilter.REQUEST_ID] shouldBe "trace-from-edge"
            }

            it("긴 X-Request-Id는 잘라서 로그 오염을 막는다") {
                val request = MockHttpServletRequest()
                request.addHeader("X-Request-Id", "x".repeat(500))

                val captured = runWith(request)

                captured[MdcRequestFilter.REQUEST_ID]!!.shouldHaveLength(64)
            }

            // MDC 는 Loki structured metadata 로 나간다. IP 는 운영 로그에 남기지 않는다(APP-1365).
            it("클라이언트 IP 는 심지 않는다") {
                val request = MockHttpServletRequest()
                request.addHeader("X-Forwarded-For", "1.2.3.4, 10.0.0.1")
                request.remoteAddr = "203.0.113.7"

                val captured = runWith(request)

                captured[clientIpKey].shouldBeNull()
            }

            it("User-Agent를 심는다") {
                val request = MockHttpServletRequest()
                request.addHeader("User-Agent", "heymoa-web/1.0")

                val captured = runWith(request)

                captured[MdcRequestFilter.USER_AGENT] shouldBe "heymoa-web/1.0"
            }

            // 스레드는 재사용된다. 안 지우면 다음 요청의 로그에 남의 User-Agent와 상관 ID가 붙는다.
            it("요청이 끝나면 MDC를 비운다") {
                runWith(MockHttpServletRequest())

                MDC.get(MdcRequestFilter.REQUEST_ID).shouldBeNull()
                MDC.get(MdcRequestFilter.USER_AGENT).shouldBeNull()
            }

            it("체인이 예외를 던져도 MDC를 비운다") {
                val chain = FilterChain { _, _ -> throw IllegalStateException("처리 실패") }

                runCatching {
                    filter.doFilter(
                        MockHttpServletRequest(),
                        MockHttpServletResponse() as HttpServletResponse,
                        chain,
                    )
                }

                MDC.get(MdcRequestFilter.REQUEST_ID).shouldBeNull()
                MDC.get(MdcRequestFilter.USER_AGENT).shouldBeNull()
            }
        }
    })
