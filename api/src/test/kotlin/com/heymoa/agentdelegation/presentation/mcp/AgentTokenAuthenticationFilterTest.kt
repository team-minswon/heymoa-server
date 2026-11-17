package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ResolveAgentDelegationHandler
import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.security.AppResponseWriter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletOutputStream
import jakarta.servlet.WriteListener
import org.springframework.dao.QueryTimeoutException
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AgentTokenAuthenticationFilterTest :
    DescribeSpec({

        afterEach { SecurityContextHolder.clearContext() }

        val delegation = ActiveAgentDelegation("0DELEGATION01", "0USER0000001", "0WORKSPACE01", false)

        fun usageHandler() = mockk<AgentDelegationUsageHandler>(relaxed = true) {
            every { retryAfter(delegation.delegationId, any()) } returns null
        }

        fun filter(usageHandler: AgentDelegationUsageHandler) = AgentTokenAuthenticationFilter(
            mockk<ResolveAgentDelegationHandler> {
                every { resolve("hm_token", any()) } returns delegation
                every { markUsed(delegation.delegationId, any()) } returns true
            },
            usageHandler,
            mockk<AppResponseWriter>(relaxed = true),
            JsonMapper.builder().build(),
            Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC),
        )

        fun request() = MockHttpServletRequest("POST", "/mcp").apply { addHeader("Authorization", "Bearer hm_token") }

        val chain = FilterChain { _, res -> res.outputStream.write("{}".toByteArray()) }

        it("클라이언트가 응답 전에 끊어도 사용 내역은 남아 상한에 든다") {
            val usageHandler = usageHandler()
            val filter = filter(usageHandler)
            val request = request()
            val disconnected = object : MockHttpServletResponse() {
                override fun getOutputStream(): ServletOutputStream = object : ServletOutputStream() {
                    override fun write(b: Int): Unit = throw IOException("클라이언트가 끊었다")

                    override fun isReady() = true

                    override fun setWriteListener(listener: WriteListener?) = Unit
                }
            }

            shouldThrow<IOException> { filter.doFilter(request, disconnected, chain) }

            verify(exactly = 1) { usageHandler.record(delegation.delegationId, any(), any(), any(), any(), any()) }
        }

        describe("토큰이 없을 때 401 의 WWW-Authenticate 는") {
            fun reject(resourceMetadataUrl: String?): MockHttpServletResponse {
                val filter = AgentTokenAuthenticationFilter(
                    mockk<ResolveAgentDelegationHandler>(),
                    usageHandler(),
                    mockk<AppResponseWriter>(relaxed = true),
                    JsonMapper.builder().build(),
                    Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC),
                    resourceMetadataUrl,
                )
                return MockHttpServletResponse().also {
                    filter.doFilter(MockHttpServletRequest("POST", "/mcp"), it, chain)
                }
            }

            it("OAuth 가 꺼져 있으면 지금처럼 Bearer 만이다") {
                reject(null).getHeader("WWW-Authenticate") shouldBe "Bearer"
            }

            it("켜져 있으면 보호 리소스 메타데이터 위치를 싣는다") {
                reject("https://api.heymoa.app/.well-known/oauth-protected-resource/mcp")
                    .getHeader("WWW-Authenticate") shouldBe
                    "Bearer resource_metadata=\"https://api.heymoa.app/.well-known/oauth-protected-resource/mcp\""
            }
        }

        it("위임 조회에서 DB 가 일시적으로 실패하면 401 이 아니라 503 으로 답한다") {
            val responseWriter = mockk<AppResponseWriter>(relaxed = true)
            val filter = AgentTokenAuthenticationFilter(
                mockk<ResolveAgentDelegationHandler> {
                    every { resolve("hm_token", any()) } throws QueryTimeoutException("DB 응답 없음")
                },
                usageHandler(),
                responseWriter,
                JsonMapper.builder().build(),
                Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC),
            )
            var chainCalled = false

            filter.doFilter(request(), MockHttpServletResponse()) { _, _ -> chainCalled = true }

            verify(exactly = 1) { responseWriter.writeError(any(), any(), AppErrorType.SERVICE_UNAVAILABLE) }
            verify(exactly = 0) { responseWriter.writeError(any(), any(), AppErrorType.UNAUTHORIZED) }
            chainCalled shouldBe false
        }

        it("도구 처리 중 예외가 나면 사용 내역을 실패로 남긴다") {
            val usageHandler = usageHandler()

            shouldThrow<IllegalStateException> {
                filter(usageHandler).doFilter(request(), MockHttpServletResponse()) { _, _ ->
                    throw IllegalStateException("도구 실패")
                }
            }

            verify(exactly = 1) {
                usageHandler.record(
                    delegation.delegationId,
                    any(),
                    AgentDelegationUsageOutcome.FAILED,
                    any(),
                    any(),
                    any(),
                )
            }
        }

        it("사용 내역 기록이 실패해도 도구 결과는 그대로 보낸다") {
            val response = MockHttpServletResponse()
            val usageHandler = usageHandler().apply {
                every { record(any(), any(), any(), any(), any(), any()) } throws IllegalStateException("DB 가 끊겼다")
            }

            filter(usageHandler).doFilter(request(), response, chain)

            response.status shouldBe 200
            response.contentAsString shouldBe "{}"
        }

        it("사용 내역을 남긴 뒤에 응답을 보낸다") {
            val response = MockHttpServletResponse()
            var committedWhenRecorded: Boolean? = null
            val usageHandler = usageHandler().apply {
                every { record(any(), any(), any(), any(), any(), any()) } answers {
                    committedWhenRecorded = response.isCommitted
                }
            }

            filter(usageHandler).doFilter(request(), response, chain)

            committedWhenRecorded shouldBe false
            response.contentAsString shouldBe "{}"
        }
    })
