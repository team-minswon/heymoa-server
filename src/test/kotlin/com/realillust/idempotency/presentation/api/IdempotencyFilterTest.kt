package com.realillust.idempotency.presentation.api

import com.realillust.common.presentation.api.security.apikey.ApiKeyPrincipal
import com.realillust.idempotency.application.IdempotencyClaimResult
import com.realillust.idempotency.application.IdempotencyCoordinator
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContext
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.ObjectMapper
import java.io.PrintWriter
import java.io.StringWriter

class IdempotencyFilterTest :
    DescribeSpec({
        val routePolicy = mockk<IdempotencyRoutePolicy>()
        val coordinator = mockk<IdempotencyCoordinator>()
        val objectMapper = ObjectMapper()
        val filter = IdempotencyFilter(routePolicy, coordinator, objectMapper)

        describe("IdempotencyFilter") {
            val request = mockk<HttpServletRequest>(relaxed = true)
            val response = mockk<HttpServletResponse>(relaxed = true)
            val filterChain = mockk<FilterChain>(relaxed = true)

            beforeEach {
                every { request.getAttribute(any()) } returns null
                every { request.setAttribute(any(), any()) } just Runs
                every { request.removeAttribute(any()) } just Runs
            }

            afterEach {
                clearMocks(routePolicy, coordinator, request, response, filterChain)
                SecurityContextHolder.clearContext()
            }

            it("Idempotency-Key 헤더가 없는 요청은 멱등성 검사를 생략하고 다음 필터로 진행한다") {
                every { routePolicy.resolveOperationId(request) } returns "analysis.create"
                every { request.getHeader("Idempotency-Key") } returns null

                filter.doFilter(request, response, filterChain)

                verify { filterChain.doFilter(request, response) }
                verify(exactly = 0) { coordinator.claim(any()) }
            }

            it("멱등성 키의 길이가 255자를 초과하는 경우 400 에러를 반환하고 요청을 중단한다") {
                val writer = PrintWriter(StringWriter())
                every { routePolicy.resolveOperationId(request) } returns "analysis.create"
                every { request.getHeader("Idempotency-Key") } returns "x".repeat(256)
                every { response.getWriter() } returns writer

                filter.doFilter(request, response, filterChain)

                verify { response.setStatus(400) }
                verify(exactly = 0) { filterChain.doFilter(any(), any()) }
            }

            it("인증 정보가 존재하지 않으면 멱등성 검사를 생략하고 다음 필터로 진행한다") {
                every { routePolicy.resolveOperationId(request) } returns "analysis.create"
                every { request.getHeader("Idempotency-Key") } returns "valid-key"
                SecurityContextHolder.clearContext()

                filter.doFilter(request, response, filterChain)

                verify { filterChain.doFilter(request, response) }
                verify(exactly = 0) { coordinator.claim(any()) }
            }

            context("유효한 인증 정보와 멱등성 키가 있는 경우") {
                val securityContext = mockk<SecurityContext>()
                val authentication = mockk<Authentication>()
                val principal = ApiKeyPrincipal(organizationId = 10L, apiKeyId = 20L, keyId = "test-key-id")

                beforeEach {
                    every { securityContext.authentication } returns authentication
                    every { authentication.principal } returns principal
                    SecurityContextHolder.setContext(securityContext)

                    every { routePolicy.resolveOperationId(request) } returns "analysis.create"
                    every { request.getHeader("Idempotency-Key") } returns "valid-key"
                    every { request.method } returns "POST"
                    every { request.inputStream } returns mockk(relaxed = true)
                }

                it("멱등성 검사 결과가 Replay인 경우 저장된 응답을 그대로 재생하고 요청을 종료한다") {
                    val writer = PrintWriter(StringWriter())
                    every { response.getWriter() } returns writer
                    every { coordinator.claim(any()) } returns IdempotencyClaimResult.Replay(
                        statusCode = 202,
                        contentType = "application/json",
                        responseBody = """{"success":true}""",
                    )

                    filter.doFilter(request, response, filterChain)

                    verify { response.setStatus(202) }
                    verify { response.setContentType("application/json") }
                    verify(exactly = 0) { filterChain.doFilter(any(), any()) }
                }

                it("멱등성 검사 결과가 Conflict인 경우 409 에러를 반환하고 요청을 중단한다") {
                    val writer = PrintWriter(StringWriter())
                    every { response.getWriter() } returns writer
                    every { coordinator.claim(any()) } returns IdempotencyClaimResult.Conflict

                    filter.doFilter(request, response, filterChain)

                    verify { response.setStatus(409) }
                    verify(exactly = 0) { filterChain.doFilter(any(), any()) }
                }

                it("멱등성 검사 결과가 InProgress인 경우 진행 중 에러(409)를 반환하고 요청을 중단한다") {
                    val writer = PrintWriter(StringWriter())
                    every { response.getWriter() } returns writer
                    every { coordinator.claim(any()) } returns IdempotencyClaimResult.InProgress

                    filter.doFilter(request, response, filterChain)

                    verify { response.setStatus(409) }
                    verify(exactly = 0) { filterChain.doFilter(any(), any()) }
                }

                it("멱등성 검사 결과가 Claimed인 경우 요청을 실행하고 완료 후 결과를 저장한다") {
                    every { coordinator.claim(any()) } returns IdempotencyClaimResult.Claimed
                    every { response.getStatus() } returns 202
                    every { response.characterEncoding } returns "UTF-8"
                    every { response.contentType } returns "application/json"
                    every { coordinator.complete(any(), 202, any(), "application/json") } just Runs

                    filter.doFilter(request, response, filterChain)

                    verify { filterChain.doFilter(any(), any()) }
                    verify { coordinator.complete(any(), 202, any(), "application/json") }
                }
            }
        }
    })
