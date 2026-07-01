package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.CaffeineRateLimitGate
import com.realillust.analysis.application.exception.RateLimitExceededException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.security.apikey.ApiKeyAuthenticationToken
import com.realillust.common.presentation.api.security.apikey.ApiKeyPrincipal
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.http.MediaType
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.ObjectMapper

class RateLimitingFilterTest :
    DescribeSpec({
        val rateLimitGate = mockk<CaffeineRateLimitGate>()
        val objectMapper = ObjectMapper()
        val filter = RateLimitingFilter(rateLimitGate, objectMapper)

        beforeEach {
            SecurityContextHolder.clearContext()
        }

        describe("RateLimitingFilter") {
            it("인증 정보가 없으면 필터를 스킵한다") {
                val request = MockHttpServletRequest("POST", "/v1/analyses").apply {
                    servletPath = "/v1/analyses"
                }
                val response = MockHttpServletResponse()
                val filterChain = MockFilterChain()

                filter.doFilter(request, response, filterChain)

                response.status shouldBe 200
            }

            it("한도 초과 예외가 발생하면 429 에러를 반환하고 차단한다") {
                val principal = ApiKeyPrincipal(organizationId = 1L, apiKeyId = 2L, keyId = "3")
                SecurityContextHolder.getContext().authentication = ApiKeyAuthenticationToken.authenticated(principal)

                val request = MockHttpServletRequest("POST", "/v1/analyses").apply {
                    servletPath = "/v1/analyses"
                }
                val response = MockHttpServletResponse()
                val filterChain = MockFilterChain()

                every { rateLimitGate.check(any()) } throws RateLimitExceededException()

                filter.doFilter(request, response, filterChain)

                response.status shouldBe 429
                response.contentType shouldBe MediaType.APPLICATION_JSON_VALUE
            }
        }
    })
