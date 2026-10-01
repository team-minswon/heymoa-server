package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ResolveAgentDelegationHandler
import com.heymoa.agentdelegation.application.dto.ActiveAgentDelegation
import com.heymoa.common.presentation.api.security.AppResponseWriter
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletOutputStream
import jakarta.servlet.WriteListener
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 끊긴 연결은 실제 포트로 재현하기 어려워 응답 스트림이 쓰기에서 실패하는 응답으로 대신한다. */
class AgentTokenAuthenticationFilterTest :
    DescribeSpec({

        afterEach { SecurityContextHolder.clearContext() }

        it("클라이언트가 응답 전에 끊어도 사용 내역은 남아 상한에 든다") {
            val delegation = ActiveAgentDelegation("0DELEGATION01", "0USER0000001", "0WORKSPACE01")
            val resolveHandler = mockk<ResolveAgentDelegationHandler> {
                every { resolve("hm_token", any()) } returns delegation
                every { markUsed(delegation.delegationId, any()) } returns true
            }
            val usageHandler = mockk<AgentDelegationUsageHandler>(relaxed = true) {
                every { retryAfter(delegation.delegationId, any()) } returns null
            }
            val filter = AgentTokenAuthenticationFilter(
                resolveHandler,
                usageHandler,
                mockk<AppResponseWriter>(relaxed = true),
                JsonMapper.builder().build(),
                Clock.fixed(Instant.parse("2026-10-01T00:00:00Z"), ZoneOffset.UTC),
            )
            val request = MockHttpServletRequest("POST", "/mcp").apply { addHeader("Authorization", "Bearer hm_token") }
            val disconnected = object : MockHttpServletResponse() {
                override fun getOutputStream(): ServletOutputStream = object : ServletOutputStream() {
                    override fun write(b: Int): Unit = throw IOException("클라이언트가 끊었다")

                    override fun isReady() = true

                    override fun setWriteListener(listener: WriteListener?) = Unit
                }
            }
            val chain = FilterChain { _, res -> res.outputStream.write("{}".toByteArray()) }

            shouldThrow<IOException> { filter.doFilter(request, disconnected, chain) }

            verify(exactly = 1) { usageHandler.record(delegation.delegationId, any(), any(), any(), any(), any()) }
        }
    })
